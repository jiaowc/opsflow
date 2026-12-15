package com.opsflow.integration.harbor;

import com.opsflow.dao.model.Component;
import com.opsflow.integration.registry.ImageRegistryService;
import com.opsflow.integration.registry.RegistryAddress;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 旧的 Harbor 凭据入口，保留方法签名兼容扩展代码，内部委托给 {@link ImageRegistryService}。
 *
 * @deprecated 改用 {@link ImageRegistryService}（支持 Harbor、通用 Registry v2）
 */
@Deprecated
@org.springframework.stereotype.Component
public class HarborCredentialService {

    @Autowired
    private ImageRegistryService imageRegistryService;

    public Component resolveComponent(Long componentId) {
        return imageRegistryService.resolveComponent(componentId);
    }

    public String getRegistryHost(Long componentId) {
        return imageRegistryService.getRegistryHost(componentId);
    }

    /** 在远程 shell 中执行的 docker login 前缀（含 &&） */
    public String buildDockerLoginPrefix(String registry, Long componentId) {
        return imageRegistryService.buildDockerLoginPrefix(registry, componentId);
    }

    public static String extractRegistryHost(String url) {
        return RegistryAddress.extractHost(url);
    }

    public static String extractRegistryFromImage(String imageFullName) {
        return RegistryAddress.extractRegistryFromImage(imageFullName);
    }
}
