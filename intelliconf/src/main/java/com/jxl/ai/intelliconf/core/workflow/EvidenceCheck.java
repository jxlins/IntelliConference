package com.jxl.ai.intelliconf.core.workflow;

import com.jxl.ai.intelliconf.dao.entity.ConfTaskAttachmentDO;
import com.jxl.ai.intelliconf.dao.entity.ConfTaskDO;
import com.jxl.ai.intelliconf.dto.resp.TaskSystemCheckRespDTO;

import java.util.Map;
import java.util.Objects;

public final class EvidenceCheck {
    public static final String CLOSE = "CLOSE_CONFERENCE_PROJECT";
    private static final Map<String, String> REQUIREMENTS = Map.of(
            "CHECK_CONFLICTS_OF_INTEREST", "冲突排查记录及处理结论",
            "RECORD_ACCEPTANCE_DECISIONS", "已复核的录用、拒稿、撤稿统计",
            "TRACK_AUTHOR_REGISTRATION", "逐稿注册核对结果及豁免记录",
            "CONDUCT_SYSTEM_REHEARSAL", "音视频、网络、签到与应急方案彩排记录",
            "FINAL_READINESS_CHECK", "人员、场地、议程、物料与应急检查清单",
            CLOSE, "出版、财务及归档交接清单");

    private EvidenceCheck() {}

    public static boolean chairCheck(ConfTaskDO task) {
        return ("FINAL_READINESS_CHECK".equals(task.getTaskCode()) || CLOSE.equals(task.getTaskCode()))
                && "SYSTEM_CHECK".equals(task.getCompletionType()) && Integer.valueOf(1).equals(task.getNeedReview())
                && "GENERAL_CHAIR".equals(task.getPrincipalRole());
    }

    public static boolean supports(String code) {
        return code != null && REQUIREMENTS.containsKey(code);
    }

    public static TaskSystemCheckRespDTO evaluate(ConfTaskDO task, ConfTaskAttachmentDO file,
                                                   Long actor, boolean authorizedReviewer, long unfinished) {
        String code = task.getTaskCode();
        var result = TaskSystemCheckRespDTO.builder().taskCode(code).checkType("SYSTEM_CHECK").canComplete(false);
        if (!supports(code)) {
            return result.message("未配置该任务的检查规则，请联系管理员。").build();
        }
        String prompt = "人工举证：" + REQUIREMENTS.get(code) + "。";
        result.evidenceRequired(true);
        if (file == null || file.getFileSize() == null || file.getFileSize() <= 0 || file.getUploadedBy() == null
                || !Objects.equals(file.getTaskId(), task.getId())
                || !Objects.equals(file.getConferenceId(), task.getConferenceId())) {
            return result.message(prompt + "请先上传本任务的证明材料。").build();
        }
        result.evidenceId(file.getId());
        if (CLOSE.equals(code) && unfinished > 0) {
            return result.message(prompt + "仍有 " + unfinished + " 项核心任务未完成。").build();
        }
        if (actor == null || (Integer.valueOf(1).equals(task.getNeedReview())
                && (!authorizedReviewer || actor.equals(file.getUploadedBy())))) {
            return result.message(prompt + "请由未上传本版材料的授权人员复核。").build();
        }
        return result.canComplete(true).message(prompt + "请核对最新材料并填写完成说明，系统未自动验证文件内容。").build();
    }
}
