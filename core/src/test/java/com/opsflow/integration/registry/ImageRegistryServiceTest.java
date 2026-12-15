package com.opsflow.integration.registry;

import com.opsflow.dao.mapper.ComponentMapper;
import com.opsflow.dao.model.Component;
import com.opsflow.service.SystemConfigService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 门面：默认仓库选择、${harbor} 取值、docker login 前缀 */
class ImageRegistryServiceTest {

    /** 只记录调用的假实现 */
    static class StubProvider implements ImageRegistryProvider {
        final String type;
        final boolean prefix;
        String password = "pw";

        StubProvider(String type, boolean prefix) {
            this.type = type;
            this.prefix = prefix;
        }

        @Override
        public String type() {
            return type;
        }

        @Override
        public String displayName() {
            return type;
        }

        @Override
        public boolean usesPathPrefix() {
            return prefix;
        }

        @Override
        public RegistryConnection connect(Component component) {
            RegistryConnection c = new RegistryConnection();
            c.setComponentId(component.getId());
            c.setHost(RegistryAddress.extractHost(component.getUrl()));
            c.setUsername("u'1");
            c.setPassword(password);
            return c;
        }

        @Override
        public Map<String, Object> testConnection(Component component) {
            return Collections.singletonMap("success", true);
        }

        @Override
        public boolean imageExists(RegistryConnection connection, ImageRef ref) {
            return "v1".equals(ref.getTag());
        }

        @Override
        public List<String> listTags(RegistryConnection connection, String namespace, String repository) {
            return Collections.singletonList(connection.getComponentId() + ":" + namespace + "/" + repository);
        }
    }

    private ImageRegistryService service;
    private ComponentMapper componentMapper;
    private SystemConfigService systemConfigService;
    private StubProvider harbor;

    private static Component component(long id, String type, String url) {
        Component c = new Component();
        c.setId(id);
        c.setType(type);
        c.setUrl(url);
        c.setStatus(1);
        return c;
    }

    @BeforeEach
    void setUp() {
        service = new ImageRegistryService();
        componentMapper = mock(ComponentMapper.class);
        ReflectionTestUtils.setField(service, "componentMapper", componentMapper);
        systemConfigService = mock(SystemConfigService.class);
        ReflectionTestUtils.setField(service, "systemConfigService", systemConfigService);
        harbor = new StubProvider("harbor", false);
        service.setProviders(Arrays.asList(harbor, new StubProvider("registry_v2", true)));
    }

    @Test
    void defaultIsTheNewestEnabledRegistryComponent() {
        when(componentMapper.selectList(any())).thenReturn(Arrays.asList(
                component(2, "harbor", "https://new.harbor"), component(1, "harbor", "https://old.harbor")));
        assertEquals(2L, service.resolveDefaultComponent().getId());
        assertEquals("new.harbor", service.getRegistryHost(null));
    }

    @Test
    void configuredDefaultWinsWhileStillEnabled() {
        when(componentMapper.selectList(any())).thenReturn(Arrays.asList(
                component(2, "harbor", "https://new.harbor"), component(1, "registry_v2", "http://reg.local:5000")));
        when(systemConfigService.get("image_registry", "defaultComponentId")).thenReturn("1");
        assertEquals("reg.local:5000", service.getRegistryHost(null));

        // 指定的组件已禁用（不在候选里）或配置不是数字：回到最新的一条
        when(systemConfigService.get("image_registry", "defaultComponentId")).thenReturn("99");
        assertEquals(2L, service.resolveDefaultComponent().getId());
        when(systemConfigService.get("image_registry", "defaultComponentId")).thenReturn("abc");
        assertEquals(2L, service.resolveDefaultComponent().getId());
    }

    @Test
    void onlyEnabledRegistryComponentsCanBeDefault() {
        Component gitlab = component(5, "gitlab", "https://git");
        Component disabled = component(6, "harbor", "https://h");
        disabled.setStatus(0);
        when(componentMapper.selectById(5L)).thenReturn(gitlab);
        when(componentMapper.selectById(6L)).thenReturn(disabled);
        when(componentMapper.selectById(7L)).thenReturn(component(7, "registry_v2", "http://r"));
        org.junit.jupiter.api.Assertions.assertThrows(RegistryException.class, () -> service.setDefaultComponent(5L));
        org.junit.jupiter.api.Assertions.assertThrows(RegistryException.class, () -> service.setDefaultComponent(6L));
        service.setDefaultComponent(7L);
        org.mockito.Mockito.verify(systemConfigService).save(org.mockito.ArgumentMatchers.eq("image_registry"),
                org.mockito.ArgumentMatchers.eq("defaultComponentId"), org.mockito.ArgumentMatchers.eq("7"),
                org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void noRegistryMeansNoHostAndNoLogin() {
        when(componentMapper.selectList(any())).thenReturn(Collections.emptyList());
        assertNull(service.getRegistryHost(null));
        assertEquals("", service.buildDockerLoginPrefix(null, null));
        assertFalse(service.verifyImagePushed("x/y/z:v1"));
    }

    @Test
    void harborKeepsHostOnlyWhileGenericRegistryKeepsPathPrefix() {
        when(componentMapper.selectList(any())).thenReturn(Collections.singletonList(
                component(3, "harbor", "https://harbor.local:8443/harbor/projects")));
        assertEquals("harbor.local:8443", service.getRegistryHost(null));

        when(componentMapper.selectList(any())).thenReturn(Collections.singletonList(
                component(4, "registry_v2", "https://docker.io/myorg/")));
        assertEquals("docker.io/myorg", service.getRegistryHost(null));
    }

    @Test
    void loginPrefixQuotesEverythingAndUsesPasswordStdin() {
        when(componentMapper.selectList(any())).thenReturn(Collections.singletonList(
                component(2, "harbor", "https://harbor.local")));
        assertEquals("echo 'pw' | docker login -u 'u'\\''1' --password-stdin 'harbor.local' && ",
                service.buildDockerLoginPrefix(null, null));
        harbor.password = null;
        assertEquals("", service.buildDockerLoginPrefix("harbor.local", null));
    }

    @Test
    void imageHostPicksTheMatchingComponent() {
        when(componentMapper.selectList(any())).thenReturn(Arrays.asList(
                component(2, "harbor", "https://a.local"), component(1, "registry_v2", "http://b.local:5000")));
        assertEquals(1L, service.resolveComponentForHost("b.local:5000").getId());
        assertEquals(2L, service.resolveComponentForHost("unknown.local").getId());
        assertTrue(service.verifyImagePushed("b.local:5000/dev/app:v1"));
        assertFalse(service.verifyImagePushed("b.local:5000/dev/app:v2"));
    }

    /** 同一主机有多个组件（如 Docker Hub 两个组织、不同账号）：登录优先用默认仓库，查镜像按路径前缀最长匹配 */
    @Test
    void sameHostPrefersDefaultForLoginAndLongestPrefixForImages() {
        when(componentMapper.selectList(any())).thenReturn(Arrays.asList(
                component(5, "registry_v2", "https://docker.io/other"), component(4, "registry_v2", "https://docker.io/team")));
        // 没指定默认：最新的那条
        assertEquals(5L, service.resolveComponentForHost("docker.io").getId());
        when(systemConfigService.get("image_registry", "defaultComponentId")).thenReturn("4");
        assertEquals(4L, service.resolveComponentForHost("docker.io").getId());

        assertEquals(4L, service.resolveComponentForImage("docker.io/team/app:v1").getId());
        assertEquals(5L, service.resolveComponentForImage("docker.io/other/app:v1").getId());
        // 前缀都不匹配：同主机里优先默认
        assertEquals(4L, service.resolveComponentForImage("docker.io/third/app:v1").getId());
    }

    @Test
    void serviceVersionsWithoutBrowseNeedANamespace() {
        when(componentMapper.selectList(any())).thenReturn(Collections.singletonList(
                component(4, "registry_v2", "http://reg.local:5000")));
        assertTrue(service.listServiceVersions("order", null).isEmpty());
        assertEquals(Collections.singletonList("4:prod/order"), service.listServiceVersions("order", " prod "));
    }

    /** 地址带路径前缀时，镜像实际在 前缀/命名空间/服务 下（${registry} 已带前缀），查标签也要带上 */
    @Test
    void tagLookupsIncludeThePathPrefix() {
        when(componentMapper.selectList(any())).thenReturn(Collections.singletonList(
                component(4, "registry_v2", "http://reg.local:5000/team")));
        assertEquals(Collections.singletonList("4:team/prod/order"), service.listServiceVersions("order", "prod"));
        assertEquals(Collections.singletonList("4:team/prod/order"), service.listTags("prod", "order"));
        // 调用方已经带了前缀时不重复拼
        assertEquals(Collections.singletonList("4:team/prod/order"), service.listTags("team/prod", "order"));
        // Harbor 没有前缀，照旧
        when(componentMapper.selectList(any())).thenReturn(Collections.singletonList(
                component(2, "harbor", "https://harbor.local/harbor")));
        assertEquals(Collections.singletonList("2:prod/order"), service.listTags("prod", "order"));
    }

    @Test
    void unknownComponentTypeIsNotARegistry() {
        assertTrue(service.isRegistryType("Harbor"));
        assertFalse(service.isRegistryType("gitlab"));
        assertEquals(false, service.testConnection(component(9, "gitlab", "x")).get("success"));
    }

    /** 能浏览的仓库：某个项目的仓库列表没取全，汇总出来的版本列表也要标明没取全，前端才会提示 */
    @Test
    void serviceVersionsKeepTheIncompleteMarkFromRepositoryLists() {
        StubProvider browsable = new StubProvider("harbor", false) {
            @Override
            public boolean supportsBrowse() {
                return true;
            }

            @Override
            public List<String> listNamespaces(RegistryConnection connection) {
                return Arrays.asList("prod", "dev");
            }

            @Override
            public List<String> listRepositories(RegistryConnection connection, String namespace) {
                List<String> repos = Arrays.asList("order", "pay");
                return "dev".equals(namespace) ? PartialList.truncated(repos, PartialList.REASON_PAGES) : repos;
            }
        };
        service.setProviders(Collections.singletonList(browsable));
        when(componentMapper.selectList(any())).thenReturn(Collections.singletonList(
                component(2, "harbor", "https://harbor.local")));

        assertEquals(null, PartialList.reasonOf(service.listServiceVersions("order", "prod")));
        assertEquals(PartialList.REASON_PAGES, PartialList.reasonOf(service.listServiceVersions("order", "dev")));
        List<String> all = service.listServiceVersions("order", null);
        assertEquals(Arrays.asList("2:prod/order", "2:dev/order"), all);
        assertEquals(PartialList.REASON_PAGES, PartialList.reasonOf(all));
        assertEquals(PartialList.REASON_PAGES, PartialList.reasonOf(service.listImages("dev")));
    }
}
