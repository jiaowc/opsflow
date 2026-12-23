package com.opsflow.integration.harbor;

import com.opsflow.integration.registry.ImageRegistryService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 旧的 Harbor 客户端入口，保留方法签名兼容扩展代码，内部委托给 {@link ImageRegistryService}（作用于默认镜像仓库）。
 *
 * @deprecated 改用 {@link ImageRegistryService}
 */
@Deprecated
@Component
public class HarborClient {

    @Autowired
    private ImageRegistryService imageRegistryService;

    public boolean imageExists(String projectName, String repositoryName, String tag) {
        String host = imageRegistryService.getRegistryHost(null);
        return imageRegistryService.verifyImagePushed(host + "/" + projectName + "/" + repositoryName + ":" + tag);
    }

    public List<String> getImageTags(String projectName, String repositoryName) {
        return imageRegistryService.listTags(projectName, repositoryName);
    }

    public boolean verifyImagePushed(String imageFullName) {
        return imageRegistryService.verifyImagePushed(imageFullName);
    }

    public List<String> listRepositories(String projectName) {
        return imageRegistryService.listRepositories(projectName);
    }

    public List<String> listImages(String projectName) {
        return imageRegistryService.listImages(projectName);
    }
}
