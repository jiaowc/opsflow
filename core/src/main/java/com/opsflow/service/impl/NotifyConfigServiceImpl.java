package com.opsflow.service.impl;

import com.opsflow.service.NotifyConfigService;
import com.opsflow.service.SystemConfigService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class NotifyConfigServiceImpl implements NotifyConfigService {

    private static final String TYPE = "notify";

    @Autowired
    private SystemConfigService systemConfigService;

    /** inboxEnabled 是旧版本的站内信总开关：以前关掉的，构建结果继续不发 */
    @Override
    public boolean isPipelineInboxEnabled() {
        return systemConfigService.getBoolean(TYPE, "inboxEnabled", true)
                && systemConfigService.getBoolean(TYPE, "pipelineInboxEnabled", true);
    }
}
