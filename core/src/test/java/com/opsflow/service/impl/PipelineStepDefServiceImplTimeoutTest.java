package com.opsflow.service.impl;

import com.opsflow.api.dto.PipelineStepDefDTO;
import com.opsflow.dao.mapper.PipelineStepDefMapper;
import com.opsflow.dao.model.PipelineStepDef;
import com.opsflow.integration.pipeline.StepDefaultTimeout;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verify;

/**
 * 新建步骤定义没填超时：按配置的默认超时保存（默认 3600 秒），不再是 60 秒；填了的照原样保存。
 */
@ExtendWith(MockitoExtension.class)
class PipelineStepDefServiceImplTimeoutTest {

    @Mock
    private PipelineStepDefMapper pipelineStepDefMapper;

    @InjectMocks
    private PipelineStepDefServiceImpl service;

    private static PipelineStepDefDTO request(Integer timeoutSeconds) {
        PipelineStepDefDTO dto = new PipelineStepDefDTO();
        dto.setName("拉代码");
        dto.setStepType("checkout");
        dto.setPhase("ci");
        dto.setTimeoutSeconds(timeoutSeconds);
        return dto;
    }

    private PipelineStepDef inserted() {
        ArgumentCaptor<PipelineStepDef> captor = ArgumentCaptor.forClass(PipelineStepDef.class);
        verify(pipelineStepDefMapper).insert(captor.capture());
        return captor.getValue();
    }

    @Test
    void missingTimeoutUsesTheDefaultOfOneHour() {
        service.create(request(null));
        assertEquals(3600, inserted().getTimeoutSeconds());
    }

    @Test
    void missingTimeoutUsesTheConfiguredDefault() {
        ReflectionTestUtils.setField(service, "stepDefaultTimeout", new StepDefaultTimeout(1800));
        service.create(request(null));
        assertEquals(1800, inserted().getTimeoutSeconds());
    }

    @Test
    void filledTimeoutIsSavedAsIs() {
        ReflectionTestUtils.setField(service, "stepDefaultTimeout", new StepDefaultTimeout(1800));
        service.create(request(60));
        assertEquals(60, inserted().getTimeoutSeconds());
    }
}
