package com.jxl.ai.intelliconf.core.workflow;

import com.jxl.ai.intelliconf.dao.entity.ConfTaskDO;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Date;
import java.util.List;

public record StageRules(String status, BigDecimal progress) {
    public static StageRules evaluate(List<ConfTaskDO> tasks, Date start, Date end, Date now) {
        long count = tasks.stream().filter(t -> !"CANCELLED".equals(t.getTaskStatus())).count();
        long done = tasks.stream().filter(t -> "COMPLETED".equals(t.getTaskStatus())).count();
        BigDecimal percent = count == 0 ? BigDecimal.ZERO :
                BigDecimal.valueOf(100 * done).divide(BigDecimal.valueOf(count), 2, RoundingMode.HALF_UP);
        String status;
        if (!tasks.isEmpty() && count == 0) status = "CANCELLED";
        else if (count > 0 && done == count) status = "COMPLETED";
        else if (start != null && now.before(start)) status = "PLANNED";
        else if (end != null && now.after(end)) status = "DELAYED";
        else status = "IN_PROGRESS";
        return new StageRules(status, percent);
    }

    public static Date clamp(Date value, Date start, Date end) {
        return value.before(start) ? start : value.after(end) ? end : value;
    }
}
