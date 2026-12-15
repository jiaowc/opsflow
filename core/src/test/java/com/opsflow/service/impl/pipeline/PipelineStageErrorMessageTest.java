package com.opsflow.service.impl.pipeline;

import com.opsflow.api.dto.PipelineStageDTO;
import com.opsflow.dao.model.BuildJobStage;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 构建历史（stage-view）的阶段带失败原因 errorMessage：只给失败阶段，取 build_job_stage.error_message 的首行、最长 200 字符；
 * 其他状态的阶段为 null（日志里本来就有「[错误] …」，同为 pipeline:view，不扩大可见范围）。
 */
class PipelineStageErrorMessageTest {

    private final PipelineJobQueryService service = new PipelineJobQueryService();

    private static BuildJobStage stage(String status, String errorMessage) {
        BuildJobStage stage = new BuildJobStage();
        stage.setId(1L);
        stage.setStepName("拉取代码");
        stage.setStatus(status);
        stage.setDurationMs(1200L);
        stage.setErrorMessage(errorMessage);
        return stage;
    }

    private PipelineStageDTO toDto(BuildJobStage stage) {
        return ReflectionTestUtils.invokeMethod(service, "toStageDTO", stage);
    }

    private static Object errorMessageOf(PipelineStageDTO dto) {
        return ReflectionTestUtils.getField(dto, "errorMessage");
    }

    @Test
    void failedStageCarriesFirstLineOfErrorMessage() {
        PipelineStageDTO dto = toDto(stage("FAILURE", "  git clone 失败：仓库不存在  \nfatal: repository not found\n"));
        assertEquals("git clone 失败：仓库不存在", errorMessageOf(dto));
    }

    @Test
    void longErrorMessageIsCutTo200Chars() {
        String longLine = "x".repeat(500);
        PipelineStageDTO dto = toDto(stage("FAILURE", longLine + "\n第二行"));
        assertEquals(200, ((String) errorMessageOf(dto)).length());
    }

    @Test
    void windowsLineBreakAndLeadingBlankLinesAreHandled() {
        PipelineStageDTO dto = toDto(stage("FAILURE", "\r\n\r\n镜像推送超时\r\n详细堆栈"));
        assertEquals("镜像推送超时", errorMessageOf(dto));
    }

    @Test
    void nonFailedStagesHaveNoErrorMessage() {
        for (String status : new String[] {"SUCCESS", "RUNNING", "PENDING", "SKIPPED"}) {
            assertNull(errorMessageOf(toDto(stage(status, "残留的错误信息"))), status);
        }
    }

    @Test
    void failedStageWithoutStoredMessageIsNull() {
        assertNull(errorMessageOf(toDto(stage("FAILURE", null))));
        assertNull(errorMessageOf(toDto(stage("FAILURE", "   \n  "))));
    }
}
