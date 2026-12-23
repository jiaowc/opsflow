package com.opsflow.service.impl.pipeline;

import com.opsflow.api.dto.PipelineStageDTO;
import com.opsflow.dao.model.BuildJobStage;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 阶段对象带上步骤类型和结果（report）：只取 output_data 里 report. 开头的键，去掉前缀，
 * 数字、布尔、失败用例转成对应类型；其他输出不往前端送。约定见 quality-steps-api.md §2。
 */
class PipelineStageReportTest {

    private final PipelineJobQueryService service = new PipelineJobQueryService();

    private static BuildJobStage stage(String status, String stepType, String outputJson) {
        BuildJobStage stage = new BuildJobStage();
        stage.setId(1L);
        stage.setStepName("测试");
        stage.setStepType(stepType);
        stage.setStatus(status);
        stage.setOutputData(outputJson);
        return stage;
    }

    private PipelineStageDTO toDto(BuildJobStage stage) {
        return ReflectionTestUtils.invokeMethod(service, "toStageDTO", stage);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> reportOf(PipelineStageDTO dto) {
        return (Map<String, Object>) ReflectionTestUtils.getField(dto, "report");
    }

    @Test
    @SuppressWarnings("unchecked")
    void testReportIsTypedAndOtherOutputsAreDropped() {
        String json = "{\"workspace\":\"/w\",\"report.kind\":\"test\",\"report.mode\":\"warn\",\"report.total\":\"130\","
                + "\"report.passed\":\"125\",\"report.failed\":\"2\",\"report.skipped\":\"3\",\"report.files\":\"12\","
                + "\"report.reportsMissing\":\"false\",\"report.truncated\":\"true\","
                + "\"report.failedCases\":\"[{\\\"suite\\\":\\\"a.B\\\",\\\"name\\\":\\\"c\\\",\\\"message\\\":\\\"boom\\\"}]\"}";
        PipelineStageDTO dto = toDto(stage("SUCCESS", "test", json));

        assertEquals("test", ReflectionTestUtils.getField(dto, "stepType"));
        Map<String, Object> report = reportOf(dto);
        assertEquals("test", report.get("kind"));
        assertEquals("warn", report.get("mode"));
        assertEquals(130, report.get("total"));
        assertEquals(2, report.get("failed"));
        assertEquals(12, report.get("files"));
        assertEquals(Boolean.TRUE, report.get("truncated"));
        assertEquals(Boolean.FALSE, report.get("reportsMissing"));
        List<Map<String, Object>> cases = (List<Map<String, Object>>) report.get("failedCases");
        assertEquals("a.B", cases.get(0).get("suite"));
        assertEquals("boom", cases.get(0).get("message"));
        assertFalse(report.containsKey("workspace"), "非 report. 开头的输出不往前端送");
    }

    @Test
    void failedStageAlsoCarriesReport() {
        PipelineStageDTO dto = toDto(stage("FAILURE", "code_scan",
                "{\"report.kind\":\"code_scan\",\"report.gate\":\"ERROR\",\"report.dashboardUrl\":\"http://s/d?id=x\"}"));
        Map<String, Object> report = reportOf(dto);
        assertEquals("ERROR", report.get("gate"));
        assertEquals("http://s/d?id=x", report.get("dashboardUrl"));
    }

    @Test
    void missingCountsAreNull() {
        PipelineStageDTO dto = toDto(stage("SUCCESS", "test",
                "{\"report.kind\":\"test\",\"report.files\":\"0\",\"report.reportsMissing\":\"true\"}"));
        Map<String, Object> report = reportOf(dto);
        assertTrue(report.containsKey("total"));
        assertNull(report.get("total"));
        assertEquals(Boolean.TRUE, report.get("reportsMissing"));
    }

    @Test
    void noReportWhenNoReportKeysOrNotFinished() {
        assertNull(reportOf(toDto(stage("SUCCESS", "build", "{\"workspace\":\"/w\"}"))));
        assertNull(reportOf(toDto(stage("SUCCESS", "build", null))));
        assertNull(reportOf(toDto(stage("SKIPPED", "test", "{\"report.kind\":\"test\"}"))), "跳过的阶段不带结果");
        assertNull(reportOf(toDto(stage("SUCCESS", "test", "不是 JSON"))));
    }

    @Test
    @SuppressWarnings("unchecked")
    void gateConditionsBecomeAList() {
        String json = "{\"report.kind\":\"code_scan\",\"report.gate\":\"ERROR\","
                + "\"report.gateConditions\":\"[{\\\"metric\\\":\\\"code_smells\\\",\\\"comparator\\\":\\\"GT\\\",\\\"threshold\\\":\\\"0\\\",\\\"actual\\\":\\\"517\\\"}]\"}";
        Map<String, Object> report = PipelineStageReports.fromOutputJson(json);
        List<Map<String, Object>> list = (List<Map<String, Object>>) report.get("gateConditions");
        assertEquals(1, list.size());
        assertEquals("code_smells", list.get(0).get("metric"));
        assertEquals("517", list.get(0).get("actual"));
    }

    @Test
    void brokenGateConditionsBecomeEmptyList() {
        Map<String, Object> report = PipelineStageReports.fromOutputJson("{\"report.kind\":\"code_scan\",\"report.gateConditions\":\"not json\"}");
        assertEquals(java.util.Collections.emptyList(), report.get("gateConditions"));
    }
}
