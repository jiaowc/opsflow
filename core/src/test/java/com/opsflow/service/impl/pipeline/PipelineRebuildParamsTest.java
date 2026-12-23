package com.opsflow.service.impl.pipeline;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opsflow.dao.mapper.BuildJobMapper;
import com.opsflow.dao.mapper.PipelineMapper;
import com.opsflow.dao.model.BuildJob;
import com.opsflow.dao.model.Pipeline;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 回滚后再点「Run」：新记录不能带着回滚时的 image / imageFullName / imageTag
 * （纯 CD 流水线除外，Run 仍沿用当前镜像）。
 */
class PipelineRebuildParamsTest {

    private static final String OLD_IMAGE = "registry.example.com/shop/order:20260101000000";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private PipelineRebuildService rebuild;
    private BuildJobMapper buildJobMapper;
    private PipelineJobSupport support;
    private BuildJob latest;

    @BeforeEach
    void setUp() {
        rebuild = MockInjector.inject(new PipelineRebuildService());
        buildJobMapper = MockInjector.field(rebuild, "buildJobMapper");
        support = MockInjector.field(rebuild, "support");

        latest = new BuildJob();
        latest.setId(30L);
        latest.setTaskName("order-dev");
        latest.setServiceId(1L);
        latest.setEnvId(10L);
        latest.setBranch("main");
        latest.setPipelineTemplateId(5L);
        latest.setImageFullName(OLD_IMAGE);
        latest.setImageTag("20260101000000");
        when(buildJobMapper.selectById(30L)).thenReturn(latest);
        when(support.resolveAnchorJob(any(BuildJob.class))).thenReturn(latest);
        when(support.resolveLatestJobInGroup(any(BuildJob.class))).thenReturn(latest);
        when(support.configuredBranch(latest)).thenReturn("main");
        when(support.parseBuildParamMap(any())).thenAnswer(inv -> new PipelineJobSupport().parseBuildParamMap(inv.getArgument(0)));
        pipelineType("cicd");
        // 环境要存在：环境已删除时重建会直接拒绝
        com.opsflow.dao.model.Env env = new com.opsflow.dao.model.Env();
        env.setId(10L);
        env.setEnvType("nonprod");
        when(MockInjector.<com.opsflow.dao.mapper.EnvMapper>field(rebuild, "envMapper").selectById(10L)).thenReturn(env);
    }

    private void pipelineType(String type) {
        PipelineMapper mapper = MockInjector.field(rebuild, "pipelineMapper");
        Pipeline pipeline = new Pipeline();
        pipeline.setId(5L);
        pipeline.setPipelineType(type);
        pipeline.setStatus(1);
        when(mapper.selectById(5L)).thenReturn(pipeline);
    }

    private static String rollbackParams() {
        return "{\"rollback\":\"true\",\"rollbackFromJobId\":\"21\",\"rollbackFromImage\":\"registry.example.com/shop/order:20260102000000\","
                + "\"image\":\"" + OLD_IMAGE + "\",\"imageFullName\":\"" + OLD_IMAGE + "\",\"imageTag\":\"20260101000000\","
                + "\"k8sNamespace\":\"dev\",\"clusterId\":\"3\",\"creatorUsername\":\"alice\"}";
    }

    /** 一路复制下来的 Run 记录：回滚标记已去掉，镜像键还在 */
    private static String chainedRunParams() {
        return "{\"image\":\"" + OLD_IMAGE + "\",\"imageFullName\":\"" + OLD_IMAGE + "\",\"imageTag\":\"20260101000000\","
                + "\"k8sNamespace\":\"dev\"}";
    }

    @SuppressWarnings("unchecked")
    private Map<String, String> insertedParams() throws Exception {
        ArgumentCaptor<BuildJob> captor = ArgumentCaptor.forClass(BuildJob.class);
        verify(buildJobMapper).insert(captor.capture());
        BuildJob inserted = captor.getValue();
        assertNull(inserted.getImageFullName(), "新记录的镜像列由本次构建回写，创建时应为空");
        assertNull(inserted.getImageTag());
        assertEquals("main", inserted.getBranch());
        return objectMapper.readValue(inserted.getBuildParameters(), Map.class);
    }

    private static void assertNoImageKeys(Map<String, String> params) {
        assertFalse(params.containsKey("image"), "不应带回滚时的 image: " + params);
        assertFalse(params.containsKey("imageFullName"), "不应带回滚时的 imageFullName: " + params);
        assertFalse(params.containsKey("imageTag"), "不应带回滚时的 imageTag: " + params);
    }

    @Test
    void runAfterRollbackDropsImageKeys() throws Exception {
        latest.setBuildParameters(rollbackParams());
        rebuild.rebuildPipelineJob(30L);
        Map<String, String> params = insertedParams();
        assertNoImageKeys(params);
        assertFalse(params.containsKey("rollback"));
        assertFalse(params.containsKey("rollbackFromJobId"));
        assertFalse(params.containsKey("rollbackFromImage"));
        assertEquals("dev", params.get("k8sNamespace"));
        assertEquals("3", params.get("clusterId"));
    }

    @Test
    void runAfterChainedRunDropsImageKeysWithoutRollbackFlag() throws Exception {
        latest.setBuildParameters(chainedRunParams());
        rebuild.rebuildPipelineJob(30L);
        Map<String, String> params = insertedParams();
        assertNoImageKeys(params);
        assertEquals("dev", params.get("k8sNamespace"));
    }

    @Test
    void webhookRebuildAfterRollbackDropsImageKeys() throws Exception {
        latest.setBuildParameters(rollbackParams());
        rebuild.rebuildForWebhook(30L, "git-bot");
        assertNoImageKeys(insertedParams());
    }

    @Test
    void ciPipelineAlsoDropsImageKeys() throws Exception {
        pipelineType("ci");
        latest.setBuildParameters(chainedRunParams());
        rebuild.rebuildPipelineJob(30L);
        assertNoImageKeys(insertedParams());
    }

    @Test
    void cdPipelineKeepsCurrentImage() throws Exception {
        pipelineType(" CD ");
        latest.setBuildParameters(rollbackParams());
        rebuild.rebuildPipelineJob(30L);
        Map<String, String> params = insertedParams();
        assertEquals(OLD_IMAGE, params.get("imageFullName"));
        assertEquals(OLD_IMAGE, params.get("image"));
        assertEquals("20260101000000", params.get("imageTag"));
        assertFalse(params.containsKey("rollback"), "回滚标记照样要去掉，否则 Run 会跳过步骤");
    }

    @Test
    void runWithoutImageKeysKeepsOtherParams() throws Exception {
        latest.setBuildParameters("{\"k8sNamespace\":\"dev\",\"creatorUsername\":\"alice\"}");
        rebuild.rebuildPipelineJob(30L);
        Map<String, String> params = insertedParams();
        assertEquals("dev", params.get("k8sNamespace"));
        assertTrue(params.containsKey("creatorUsername"));
    }

    /** 序列化失败时不能把带 rollback=true 的原参数原样返回（会以回滚模式重建、跳过 CI），要报错 */
    @Test
    void serializeFailureDoesNotKeepRollbackFlag() throws Exception {
        ObjectMapper broken = mock(ObjectMapper.class);
        when(broken.writeValueAsString(any())).thenThrow(new JsonProcessingException("boom") { });
        ReflectionTestUtils.setField(rebuild, "objectMapper", broken);

        assertThrows(IllegalStateException.class, () -> rebuild.copyParamsForFullRebuild(rollbackParams(), false));
    }

    /** 点「运行」：新记录带上任务的副本数配置，实际用的值执行时重新取，不沿用上一条记录的 */
    @Test
    void runCopiesTaskReplicasButNotTheAppliedValue() {
        latest.setStatus(com.opsflow.common.constant.BuildStatus.SUCCESS);
        latest.setReplicas(4);
        latest.setAppliedReplicas(4);
        rebuild.rebuildPipelineJob(30L);
        org.mockito.ArgumentCaptor<BuildJob> captor = org.mockito.ArgumentCaptor.forClass(BuildJob.class);
        verify(buildJobMapper).insert(captor.capture());
        org.junit.jupiter.api.Assertions.assertEquals(Integer.valueOf(4), captor.getValue().getReplicas());
        org.junit.jupiter.api.Assertions.assertNull(captor.getValue().getAppliedReplicas());
    }
}
