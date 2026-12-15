package com.opsflow.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.AuditLogMapper;
import com.opsflow.dao.model.AuditLog;
import com.opsflow.service.AuditRetentionService;
import com.opsflow.service.SystemConfigService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@Service
public class AuditRetentionServiceImpl implements AuditRetentionService {

    static final String INVALID_DAYS = "保留天数只能是 0（永久保留）或 " + MIN_DAYS + "～" + MAX_DAYS + " 之间的整数";

    /** 每天固定时间：秒为 0，分、时是数字，日 / 月 / 周都不限 */
    private static final Pattern DAILY_CRON = Pattern.compile("^0\\s+(\\d{1,2})\\s+(\\d{1,2})\\s+[*?]\\s+\\*\\s+[*?]$");

    @Value("${opsflow.retention.audit-days:180}")
    private int configDays;

    @Value("${opsflow.retention.enabled:true}")
    private boolean enabled;

    @Value("${opsflow.retention.cron:0 30 3 * * ?}")
    private String cron;

    @Autowired
    private SystemConfigService systemConfigService;

    @Autowired
    private AuditLogMapper auditLogMapper;

    @Override
    public int effectiveDays() {
        Integer page = pageDays();
        return page != null ? page : Math.max(configDays, 0);
    }

    @Override
    public Map<String, Object> status() {
        Integer page = pageDays();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("days", page != null ? page : Math.max(configDays, 0));
        out.put("source", page != null ? "page" : "config");
        out.put("configDays", configDays);
        out.put("enabled", enabled);
        out.put("dailyTime", dailyTime(cron));
        out.put("cron", cron);
        out.put("minDays", MIN_DAYS);
        out.put("maxDays", MAX_DAYS);
        return out;
    }

    @Override
    public void save(int days) {
        int valid = parseDays(days);
        systemConfigService.save(CONFIG_TYPE, AUDIT_DAYS_KEY, String.valueOf(valid), "操作审计保留天数（页面设置，0 = 永久保留）");
    }

    /** SystemConfigService 没有删除；空值读取时当作没有，效果同删除 */
    @Override
    public void reset() {
        systemConfigService.save(CONFIG_TYPE, AUDIT_DAYS_KEY, "", null);
    }

    @Override
    public long countExpired(int days) {
        if (parseDays(days) == 0) {
            return 0;
        }
        Long n = auditLogMapper.selectCount(new LambdaQueryWrapper<AuditLog>()
                .lt(AuditLog::getCreateTime, LocalDateTime.now().minusDays(days)));
        return n != null ? n : 0;
    }

    @Override
    public int parseDays(Object raw) {
        if (raw instanceof Integer || raw instanceof Long || raw instanceof Short) {
            long v = ((Number) raw).longValue();
            if (v == 0 || (v >= MIN_DAYS && v <= MAX_DAYS)) {
                return (int) v;
            }
        }
        throw new BusinessException(INVALID_DAYS);
    }

    /** 页面设置；没有或不合法（有人直接改库）时返回 null，按配置文件 */
    private Integer pageDays() {
        String stored = systemConfigService.get(CONFIG_TYPE, AUDIT_DAYS_KEY);
        if (stored == null) {
            return null;
        }
        try {
            return parseDays(Integer.valueOf(stored));
        } catch (NumberFormatException | BusinessException e) {
            log.warn("页面设置的审计保留天数不合法，按配置文件: {}", stored);
            return null;
        }
    }

    /** 每天固定时间的 cron 返回 HH:mm，否则 null */
    static String dailyTime(String cron) {
        if (cron == null) {
            return null;
        }
        Matcher m = DAILY_CRON.matcher(cron.trim());
        if (!m.matches()) {
            return null;
        }
        int minute = Integer.parseInt(m.group(1));
        int hour = Integer.parseInt(m.group(2));
        if (minute > 59 || hour > 23) {
            return null;
        }
        return String.format("%02d:%02d", hour, minute);
    }
}
