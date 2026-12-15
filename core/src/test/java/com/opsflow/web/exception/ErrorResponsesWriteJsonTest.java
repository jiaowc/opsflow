package com.opsflow.web.exception;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@link ErrorResponses#writeJson}（拦截器直接写响应时用）：message 里有引号、反斜杠、换行时也必须是合法 JSON，
 * 字段值和传入的一致；code 为 null 时不输出。以前拦截器用字符串拼接，遇到这些字符会生成非法 JSON。
 */
class ErrorResponsesWriteJsonTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void specialCharactersAreEscaped() throws Exception {
        String message = "含\"引号\"、反斜杠\\和\n换行";
        MockHttpServletResponse response = new MockHttpServletResponse();
        ErrorResponses.writeJson(response, HttpStatus.FORBIDDEN, message, message, "a\"b");

        JsonNode json = MAPPER.readTree(response.getContentAsString(StandardCharsets.UTF_8));
        assertEquals(403, response.getStatus());
        assertEquals(message, json.get("error").asText());
        assertEquals(message, json.get("message").asText());
        assertEquals("a\"b", json.get("code").asText());
        assertEquals(3, json.size());
    }

    @Test
    void codeIsOmittedWhenNull() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        ErrorResponses.writeJson(response, HttpStatus.UNAUTHORIZED, "类别", "说明", null);
        assertEquals(401, response.getStatus());
        assertEquals("application/json;charset=UTF-8", response.getContentType());
        assertEquals("{\"error\":\"类别\",\"message\":\"说明\"}", response.getContentAsString(StandardCharsets.UTF_8));
    }
}
