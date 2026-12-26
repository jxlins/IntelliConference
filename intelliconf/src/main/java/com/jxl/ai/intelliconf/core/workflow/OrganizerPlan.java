package com.jxl.ai.intelliconf.core.workflow;

import com.jxl.ai.intelliconf.common.convention.exception.ClientException;
import java.time.*;
import java.util.*;

public final class OrganizerPlan {
    public record Settings(String mode, String zone, String language, Set<String> features, Map<String,String> dates) {
        boolean has(String key) { return features.contains(key); }
    }
    public record Window(String code, String name, Date start, Date end) {}
    public record Template(Long id, String stage, String code, String name, String description, String role,
                           String type, String completion, int review, int core, int order, String base,
                           Integer from, Integer until) {}
    public record Item(Long template, String stage, String code, String name, String description, String role,
                       String type, String completion, int review, int core, int order, Date start, Date end) {}
    public record Excluded(String code, String name, String reason) {}
    public static final List<String> RESULT_FLOW = List.of("IMPORT_EXTERNAL_RESULTS","ACK_RESULTS","TRACK_AUTHOR_REGISTRATION");
    public static final Map<String,String> MATERIALS = Map.of("COLLECT_CAMERA_READY_PAPERS","FINAL",
            "COLLECT_COPYRIGHT_FORMS","RIGHTS");

    public static String instructions(String code, String fallback) {
        return switch (code) {
            case "IMPORT_EXTERNAL_RESULTS" -> "程序主席在论文台账导入全部结果，核对未决稿后完成任务，交会议秘书签收。";
            case "ACK_RESULTS" -> "会议秘书在论文与作者签收最新名单，处理会务台账中的待办交接，返回完成任务后交注册主席。";
            case "TRACK_AUTHOR_REGISTRATION" -> "注册主席检查缺口稿号，联系组织者登记或更正注册，再重新检查。";
            case "COLLECT_CAMERA_READY_PAPERS","COLLECT_COPYRIGHT_FORMS" -> "出版主席在论文与作者逐稿登记凭据。仍缺材料时可申请例外，由其他组织者或大会主席审批。";
            default -> fallback;
        };
    }

    final Settings settings;
    final Map<String,Date> dates = new HashMap<>();
    final Map<String,Window> stages = new LinkedHashMap<>();
    final List<Item> items = new ArrayList<>();
    final List<Excluded> skipped = new ArrayList<>();
    final List<String> warnings = new ArrayList<>();
    private final ZoneId zone;

    public OrganizerPlan(Settings config, List<Template> templates) {
        settings = config;
        if (config == null || config.features()==null || config.dates()==null || config.zone()==null
                || !ZoneId.getAvailableZoneIds().contains(config.zone()) || config.language()==null
                || config.language().isBlank() || config.language().length()>80
                || config.mode()==null || !Set.of("ONLINE","HYBRID","ONSITE").contains(config.mode())) {
            throw new ClientException("请检查会议形式、语言与时区");
        }
        zone = ZoneId.of(config.zone());
        Date launch = date("launch"), start = date("start"), end = date("end"), close = date("close");
        if (!launch.before(start) || end.before(start) || !close.after(end)) throw new ClientException("请核对立项、开会、闭幕和预计结项时间");
        boolean papers = config.has("papers");
        Date submission = papers ? date("submission") : launch;
        Date notice = papers ? date("notice") : launch;
        Date registration = date("registration");
        Date author = papers ? date("author") : registration;
        if (papers && (submission.before(launch) || !submission.before(notice) || !notice.before(start)
                || author.before(notice) || author.after(registration))) throw new ClientException("需满足立项 ≤ 截稿 < 通知 ≤ 作者注册截止 ≤ 常规注册截止");
        if (registration.before(launch) || registration.after(start)) throw new ClientException("常规注册截止应在立项与开会之间");
        if (config.has("paid") && config.has("early")) between(date("early"),notice,registration,"早鸟截止");
        if (papers && config.has("publication")) {
            between(date("final"),notice,start,"终稿截止");
            between(date("rights"),notice,start,"授权截止");
            between(date("delivery"),end,close,"出版交付");
        }
        stage("CONFERENCE_STARTUP","立项与启动",launch,papers ? submission : start);
        if (papers) {
            stage("CALL_FOR_PAPERS","征文与投稿支持",launch,min(shift(submission,3),notice));
            stage("REVIEW","外部评审交接",submission,notice);
        }
        stage("REGISTRATION","注册与出版材料",launch,start);
        stage("CONFERENCE_PREPARATION","议程与会务准备",launch,start);
        stage("CONFERENCE_DAYS","会议执行",start,end);
        stage("POST_CONFERENCE","会后交付与归档",end,close);
        for (Template t : templates) {
            String reason = exclusion(t);
            if (reason != null) skipped.add(new Excluded(t.code(),t.name(),reason));
            else schedule(t);
        }
        supplement();
    }

    private Date date(String key) {
        try {
            var local = LocalDateTime.parse(settings.dates().getOrDefault(key,"").replace(' ','T'));
            if (zone.getRules().getValidOffsets(local).size()!=1) throw new ClientException("时间落在夏令时跳过或重复区间，请重新选择");
            Date value = Date.from(local.atZone(zone).toInstant());
            dates.put(key,value);
            return value;
        } catch (DateTimeException | NullPointerException e) {
            throw new ClientException("请填写所有适用的关键日期");
        }
    }
    private void between(Date date, Date first, Date last, String field) {
        if (date.before(first) || date.after(last)) throw new ClientException(field + "不在允许的时间范围内");
    }
    private void stage(String code,String name,Date start,Date end) { stages.put(code,new Window(code,name,start,end)); }
    private Date min(Date a, Date b) { return a.before(b) ? a : b; }
    private Date shift(Date d,int days) { return Date.from(d.toInstant().atZone(zone).plusDays(days).toInstant()); }

    private String exclusion(Template t) {
        String code = t.code();
        if (!stages.containsKey(t.stage())) return "无投稿";
        if (t.stage().equals("REVIEW")) return "改由外部平台办理，主线仅跟踪交接";
        if (!settings.has("papers") && Set.of("IMPORT_POTENTIAL_AUTHOR_LIST","TRACK_AUTHOR_REGISTRATION",
                "CONFIRM_PRESENTER_LIST","SEND_REGISTRATION_REMINDERS").contains(code)) return "无投稿";
        if (!dates.containsKey("final") && Set.of("CONFIRM_PUBLICATION_PLAN","COLLECT_CAMERA_READY_PAPERS",
                "VERIFY_CAMERA_READY_FORMAT","COLLECT_COPYRIGHT_FORMS","PUBLISH_PROCEEDINGS").contains(code)) return "无论文出版";
        if ("ONLINE".equals(settings.mode()) && Set.of("CONFIRM_VENUE_AND_ROOMS","PREPARE_CONFERENCE_MATERIALS",
                "ARRANGE_CATERING_AND_HOTELS","OPEN_ONSITE_REGISTRATION","OPERATE_VENUE_SERVICES").contains(code)) return "纯线上";
        if (!settings.has("paid") && Set.of("VERIFY_REGISTRATION_PAYMENTS","SEND_REGISTRATION_REMINDERS").contains(code)) return "免注册费";
        if (!dates.containsKey("early") && code.equals("CLOSE_EARLY_BIRD_REGISTRATION")) return "无早鸟";
        if (!settings.has("mail") && ("EMAIL".equals(t.type()) || code.equals("CONFIGURE_MAIL_ACCOUNT")
                || code.equals("IMPORT_POTENTIAL_AUTHOR_LIST") || code.equals("UPDATE_POTENTIAL_AUTHORS"))) return "不使用站内邮件";
        if (Set.of("SEND_FORMAT_REVISION","DECIDE_EXTENSION").contains(code)) return "仅异常时办理";
        if (code.equals("ARRANGE_CATERING_AND_HOTELS")) return "按餐饮与住宿选项分别安排";
        return switch (code) {
            case "FOLLOW_UP_SPONSORS" -> settings.has("sponsor") ? null : "无赞助";
            case "ISSUE_CERTIFICATES" -> settings.has("certificate") ? null : "不发证书";
            case "PROCESS_VISA_INVITATION_LETTERS" -> settings.has("visa") && !"ONLINE".equals(settings.mode()) ? null : "无签证服务";
            case "SCHEDULE_TECHNICAL_SESSIONS" -> settings.has("tracks") ? null : "单会场";
            default -> null;
        };
    }

    private void schedule(Template t) {
        Window w = stages.get(t.stage());
        Date base = "STAGE_END_TIME".equals(t.base()) ? w.end() : w.start();
        Date a = t.from()==null ? w.start() : shift(base,t.from());
        Date b = t.until()==null ? w.end() : shift(base,t.until());
        String name = t.name();
        switch (t.code()) {
            case "CLOSE_SUBMISSIONS","EXPORT_SUBMISSIONS","CHECK_PAPER_FORMAT","ORGANIZE_REVIEW_PAPERS","REPORT_SUBMISSIONS" -> {
                a=dates.get("submission"); b=w.end();
            }
            case "SEND_SUBMISSION_REMINDERS" -> { b=dates.get("submission"); a=shift(b,-7); }
            case "COLLECT_CAMERA_READY_PAPERS" -> { a=dates.get("notice"); b=dates.get("final"); }
            case "VERIFY_CAMERA_READY_FORMAT" -> { a=dates.get("final"); b=w.end(); }
            case "COLLECT_COPYRIGHT_FORMS" -> { a=dates.get("notice"); b=dates.get("rights"); }
            case "TRACK_AUTHOR_REGISTRATION","CONFIRM_PRESENTER_LIST" -> { a=dates.get("notice"); b=dates.get("author"); }
            case "VERIFY_REGISTRATION_PAYMENTS","GENERATE_REGISTRATION_REPORT" -> { a=w.start(); b=dates.get("registration"); }
            case "CLOSE_EARLY_BIRD_REGISTRATION" -> { a=dates.get("early"); b=dates.get("registration"); }
            case "SEND_REGISTRATION_REMINDERS" -> { b=dates.get("author"); a=shift(b,-7); }
            case "OPEN_REGISTRATION" -> { name="开放参会注册通道"; b=min(shift(a,14),dates.get("registration")); }
            case "PUBLISH_REGISTRATION_GUIDE" -> { name="发布参会注册指南"; b=dates.get("registration"); }
            case "PUBLISH_PROCEEDINGS" -> { a=w.start(); b=dates.get("delivery"); }
            case "CLOSE_CONFERENCE_PROJECT","ARCHIVE_CONFERENCE_MATERIALS","SETTLE_CONFERENCE_FINANCES" -> { a=w.start(); b=w.end(); }
            case "RUN_CLOSING_CEREMONY" -> { name=settings.has("awards") ? t.name() : "执行闭幕式"; a=w.start(); b=w.end(); }
            case "OPEN_ONSITE_REGISTRATION","RUN_OPENING_CEREMONY" -> b=min(shift(w.start(),1),w.end());
            default -> {
                if (w.code().equals("CONFERENCE_DAYS")) b=w.end();
                if (w.code().equals("CALL_FOR_PAPERS")) b=dates.get("submission");
            }
        }
        if (a.equals(b)) {
            if (a.after(w.start()) && a.equals(w.end())) a = StageRules.clamp(shift(b,-1),w.start(),w.end());
            else b = min(shift(a,1),w.end());
        }
        if (a.before(w.start()) || b.after(w.end()) || a.after(b) || a.equals(b)) {
            warnings.add(name+"：窗口过短或超出阶段，已按阶段边界调整");
            a=StageRules.clamp(a,w.start(),w.end());
            b=StageRules.clamp(b,w.start(),w.end());
            if (!a.before(b)) { a=w.start(); b=w.end(); }
        }
        items.add(new Item(t.id(),t.stage(),t.code(),name,instructions(t.code(),name+"，记录结果及例外"),t.role(),t.type(),
                MATERIALS.containsKey(t.code()) ? "SYSTEM_CHECK" : t.completion(),t.review(),t.core(),t.order(),a,b));
    }

    private void add(String stage,String code,String title,String role) {
        Window w = stages.get(stage);
        items.add(new Item(null,stage,code,title,instructions(code,title+"，填写负责人核对结果"),role,"MANUAL","MANUAL_CONFIRM",
                0,1,1000+items.size(),w.start(),w.end()));
    }

    private void supplement() {
        String setup="CONFERENCE_STARTUP", prep="CONFERENCE_PREPARATION", live="CONFERENCE_DAYS";
        add(setup,"HOST_APPROVAL","确认主办授权、规模与岗位替补","GENERAL_CHAIR");
        add(setup,"PLAN_BUDGET","测算预算、费用及盈亏平衡","FINANCE_OFFICER");
        add(setup,"ACCESS_POLICY","公布行为准则、隐私及无障碍支持渠道","SECRETARY");
        add(prep,"EMERGENCY_PLAN","确认应急联系人、故障替代和交接方案","LOCAL_CHAIR");
        if (settings.has("papers")) {
            add(setup,"REVIEW_CONTACT","确认外部评审对接人与时间表","PROGRAM_CHAIR");
            add("REVIEW","HANDOVER_BATCH","核对截稿批次并确认外部签收","PROGRAM_CHAIR");
            add("REVIEW","IMPORT_EXTERNAL_RESULTS","核对外部录用结果、撤稿与未决项","PROGRAM_CHAIR");
            add("REVIEW","ACK_RESULTS",settings.has("externalNotice") ? "登记外部通知回执并移交名单" : "核对结果通知与名单交接","SECRETARY");
        }
        if (!settings.mode().equals("ONLINE")) {
            add(setup,"VENUE_CONTRACT","比选场地并确认合同、定金和取消节点","LOCAL_CHAIR");
            if (settings.has("hotel")) add(prep,"BOOK_ROOMS","确认住宿与接待名单","LOCAL_CHAIR");
            if (settings.has("food")) add(prep,"CATERING","核对餐饮人数和特殊需求","LOCAL_CHAIR");
        } else add(live,"ONLINE_CHECKIN","核对线上参会凭据","REGISTRATION_CHAIR");
        if (!settings.mode().equals("ONSITE") || settings.has("stream")) {
            add(prep,"ONLINE_ROOM","测试会场链接、字幕、录制授权和备用连接","LOCAL_CHAIR");
            add(live,"REMOTE_SUPPORT","远程接入、候场与直播值守","LOCAL_CHAIR");
        }
        if (settings.has("volunteers")) add(prep,"VOLUNTEER_ROTA","安排志愿者班次与交接","LOCAL_CHAIR");
        if (settings.has("sponsor")) add(setup,"SPONSOR_AGREEMENT","确认赞助协议、展位与交付权益","GENERAL_CHAIR");
        if (settings.has("tracks")) add(prep,"CHECK_PROGRAM_CONFLICTS","检查会场容量、讲者与主持人冲突","PROGRAM_CHAIR");
        add(live,"ACTUAL_PRESENTATIONS","按场次记录实际报告、缺席与替补","PROGRAM_CHAIR");
        add("POST_CONFERENCE","HANDOVER_NEXT","确认访问回收、数据保留期限与下届交接","SECRETARY");
    }
}
