package com.opsflow.integration.pipeline;

import com.opsflow.api.dto.TemplateVariableCheckDTO;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Dockerfile 模版：去掉注释、空行和 ARG 后，第一条指令必须是 FROM，否则 docker build 一定失败。
 */
class PipelineTemplateDockerfileFromTest {

    private static List<TemplateVariableCheckDTO.StructureError> check(String content) {
        return PipelineTemplateStructureChecker.check("dockerfile", content);
    }

    private static void assertPass(String content) {
        List<TemplateVariableCheckDTO.StructureError> errors = check(content);
        assertTrue(errors.isEmpty(), errors.toString());
    }

    @Test
    void fromFirstPasses() {
        assertPass("FROM eclipse-temurin:8-jre\nWORKDIR /app\nEXPOSE ${servicePort}\n");
    }

    @Test
    void commentsBlankLinesAndParserDirectivesBeforeFromPass() {
        assertPass("# syntax=docker/dockerfile:1\n# 通用后端镜像\n\n   \nFROM nginx:1.30-alpine\n");
    }

    @Test
    void argBeforeFromPasses() {
        assertPass("ARG BASE=eclipse-temurin:17-jre\nARG A=1 \\\n    B=2\nFROM ${BASE}\n");
    }

    @Test
    void lowercaseFromPasses() {
        assertPass("from alpine:3.20 as build\nRUN echo ok\n");
    }

    @Test
    void escapeDirectiveIsHonoured() {
        assertPass("# escape=`\nARG A=1 `\n    B=2\nFROM mcr.microsoft.com/windows/servercore:ltsc2022\n");
    }

    @Test
    void otherInstructionBeforeFromIsReported() {
        List<TemplateVariableCheckDTO.StructureError> errors = check("# 镜像\n\nWORKDIR /app\nFROM alpine:3.20\n");
        assertEquals(1, errors.size(), errors.toString());
        assertEquals(Integer.valueOf(3), errors.get(0).getLine());
        assertTrue(errors.get(0).getMessage().contains("WORKDIR"), errors.toString());
        assertTrue(errors.get(0).getMessage().contains("FROM"), errors.toString());
    }

    @Test
    void instructionAfterArgContinuationIsReported() {
        List<TemplateVariableCheckDTO.StructureError> errors = check("ARG A=1 \\\n    B=2\nRUN echo hi\n");
        assertEquals(1, errors.size(), errors.toString());
        assertEquals(Integer.valueOf(3), errors.get(0).getLine());
    }

    @Test
    void missingFromIsReported() {
        List<TemplateVariableCheckDTO.StructureError> errors = check("# 只有注释\nARG A=1\n");
        assertEquals(1, errors.size(), errors.toString());
        assertNull(errors.get(0).getLine());
        assertTrue(errors.get(0).getMessage().contains("FROM"), errors.toString());
    }

    @Test
    void fromWithoutImageIsReported() {
        List<TemplateVariableCheckDTO.StructureError> errors = check("FROM   \nRUN echo hi\n");
        assertEquals(1, errors.size(), errors.toString());
        assertEquals(Integer.valueOf(1), errors.get(0).getLine());
    }

    @Test
    void describeUsesDockerfileLabel() {
        String message = PipelineTemplateStructureChecker.describe("dockerfile", check("RUN echo hi\n"));
        assertTrue(message.startsWith("Dockerfile 模版内容有误：第 1 行"), message);
    }
}
