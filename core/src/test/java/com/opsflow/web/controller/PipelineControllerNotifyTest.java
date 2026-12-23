package com.opsflow.web.controller;

import com.opsflow.api.dto.PipelineDTO;
import com.opsflow.api.dto.PipelineNotifyTargetDTO;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.PipelineMapper;
import com.opsflow.dao.model.Pipeline;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 流水线模版的「结果通知」：保存、没带不改、清空、克隆、校验 */
class PipelineControllerNotifyTest {

    private static final String SAVED = "[{\"channelId\":3,\"onSuccess\":false,\"onFailure\":true,\"mentionOnFailure\":true}]";

    private PipelineController controller;
    private PipelineMapper mapper;
    private Pipeline stored;

    @BeforeEach
    void setUp() {
        controller = MockInjector.inject(new PipelineController());
        mapper = MockInjector.field(controller, "pipelineMapper");
        stored = new Pipeline();
        stored.setId(4L);
        stored.setName("商城发布");
        stored.setPipelineType("cicd");
        stored.setNotifyConfig(SAVED);
        when(mapper.selectById(4L)).thenReturn(stored);
    }

    private static PipelineNotifyTargetDTO target(Long channelId, Boolean onSuccess, Boolean onFailure, Boolean mention) {
        PipelineNotifyTargetDTO t = new PipelineNotifyTargetDTO();
        t.setChannelId(channelId);
        t.setOnSuccess(onSuccess);
        t.setOnFailure(onFailure);
        t.setMentionOnFailure(mention);
        return t;
    }

    private static PipelineDTO request(List<PipelineNotifyTargetDTO> targets) {
        PipelineDTO dto = new PipelineDTO();
        dto.setName("商城发布");
        dto.setPipelineType("cicd");
        dto.setNotifyTargets(targets);
        return dto;
    }

    @Test
    void 新建时保存_没带就不设置() {
        PipelineDTO created = controller.createPipeline(request(Collections.singletonList(target(3L, null, true, true))));
        assertEquals(1, created.getNotifyTargets().size());
        controller.createPipeline(request(null));
        ArgumentCaptor<Pipeline> captor = ArgumentCaptor.forClass(Pipeline.class);
        verify(mapper, org.mockito.Mockito.times(2)).insert(captor.capture());
        assertEquals(Arrays.asList(SAVED, null), Arrays.asList(
                captor.getAllValues().get(0).getNotifyConfig(), captor.getAllValues().get(1).getNotifyConfig()));
    }

    @Test
    void 更新时没带不改_空列表清空() {
        controller.updatePipeline(4L, request(null));
        assertEquals(SAVED, stored.getNotifyConfig());
        assertEquals(0, controller.updatePipeline(4L, request(Collections.emptyList())).getNotifyTargets().size());
        assertEquals("[]", stored.getNotifyConfig());
    }

    @Test
    void 克隆时一起复制() {
        controller.clonePipeline(4L, null);
        ArgumentCaptor<Pipeline> captor = ArgumentCaptor.forClass(Pipeline.class);
        verify(mapper).insert(captor.capture());
        assertEquals(SAVED, captor.getValue().getNotifyConfig());
    }

    @Test
    void 没选机器人_重复选_成功失败都没勾_都拒绝() {
        for (List<PipelineNotifyTargetDTO> bad : Arrays.asList(
                Collections.singletonList(target(null, true, true, false)),
                Arrays.asList(target(3L, true, true, false), target(3L, true, false, false)),
                Collections.singletonList(target(3L, false, null, true)))) {
            assertThrows(BusinessException.class, () -> controller.updatePipeline(4L, request(bad)));
        }
        assertEquals(SAVED, stored.getNotifyConfig());
    }

    @Test
    void 没勾失败时_失败时at不保留() {
        controller.updatePipeline(4L, request(Collections.singletonList(target(3L, true, false, true))));
        assertEquals("[{\"channelId\":3,\"onSuccess\":true,\"onFailure\":false,\"mentionOnFailure\":false}]", stored.getNotifyConfig());
    }
}
