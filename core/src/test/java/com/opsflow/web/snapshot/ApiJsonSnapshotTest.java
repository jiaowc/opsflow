package com.opsflow.web.snapshot;

import com.opsflow.api.dto.BuildRequest;
import com.opsflow.api.dto.ClusterCheckRequest;
import com.opsflow.api.dto.GitRefBatchRequest;
import com.opsflow.api.dto.PipelineRetryRequest;
import com.opsflow.api.dto.RollbackRequest;
import com.opsflow.api.dto.UserDTO;
import com.opsflow.common.exception.AccessDeniedException;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.common.exception.NotFoundException;
import com.opsflow.web.assets.StaticAssetVersions;
import com.opsflow.web.exception.ApiAwareErrorController;
import com.opsflow.web.exception.ApiErrorAttributes;
import com.opsflow.web.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;

import jakarta.servlet.RequestDispatcher;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 接口 JSON 快照：用和线上相同的 Spring Boot 自动配置（JSON 转换器、config/application.yml 里的 spring.jackson.*、
 * 全局异常处理、/error 控制器）序列化固定数据，结果与 {@value #SNAPSHOT} 逐字比较。
 * 覆盖：全部实体（dao.model）和 DTO（api.dto）填满 / 全空两种、常见值类型、请求体反序列化、各类错误响应。
 * <p>
 * 用途：升级 Spring Boot / Jackson 时保证接口输出不变。确有意改变输出时重新生成并在 UPGRADE 写明：
 * {@code mvn -pl core test -Dtest=ApiJsonSnapshotTest -Dsnapshot.update=true}
 * </p>
 */
@SpringBootTest(classes = ApiJsonSnapshotTest.SnapshotApp.class, webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {
                // 和线上一样读部署目录的配置（测试在 core/ 下运行）；库不连接，迁移不执行
                "spring.config.location=file:../config/application.yml",
                "spring.flyway.enabled=false",
                "opsflow.db.migrate-on-startup=false"
        })
class ApiJsonSnapshotTest {

    static final String SNAPSHOT = "src/test/resources/snapshot/api-json.txt";

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @Import({SnapshotController.class, GlobalExceptionHandler.class, ApiAwareErrorController.class,
            ApiErrorAttributes.class, StaticAssetVersions.class})
    static class SnapshotApp {
    }

    @RestController
    static class SnapshotController {

        @GetMapping("/api/snapshot/model/{name}/{variant}")
        public Object model(@PathVariable String name, @PathVariable String variant) throws Exception {
            Class<?> type = Class.forName(name);
            return "full".equals(variant) ? SnapshotFixtures.filled(type) : SnapshotFixtures.newInstance(type);
        }

        @GetMapping("/api/snapshot/values")
        public Map<String, Object> values() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("localDateTime", SnapshotFixtures.TIME);
            m.put("localDate", LocalDate.of(2026, 1, 2));
            m.put("localTime", LocalTime.of(3, 4, 5));
            m.put("localTimeNanos", LocalTime.of(3, 4, 5, 120_000_000));
            m.put("instant", SnapshotFixtures.DATE.toInstant());
            m.put("date", SnapshotFixtures.DATE);
            m.put("sqlTimestamp", new java.sql.Timestamp(SnapshotFixtures.DATE.getTime()));
            m.put("bigLong", 9007199254740993L);
            m.put("double", 0.1d + 0.2d);
            m.put("bigDecimal", new BigDecimal("12.340"));
            m.put("enum", MediaTypeKind.JSON);
            m.put("bytes", new byte[]{1, 2, 3});
            m.put("emptyList", new ArrayList<>());
            m.put("nullValue", null);
            m.put("char", 'x');
            m.put("nested", Map.of("a", 1));
            return m;
        }

        @PostMapping("/api/snapshot/echo-user")
        public UserDTO echoUser(@RequestBody UserDTO body) {
            return body;
        }

        @PostMapping("/api/snapshot/echo-build")
        public BuildRequest echoBuild(@RequestBody BuildRequest body) {
            return body;
        }

        @PostMapping("/api/snapshot/echo-rollback")
        public RollbackRequest echoRollback(@RequestBody RollbackRequest body) {
            return body;
        }

        @PostMapping("/api/snapshot/echo-retry")
        public PipelineRetryRequest echoRetry(@RequestBody PipelineRetryRequest body) {
            return body;
        }

        @PostMapping("/api/snapshot/echo-gitref")
        public GitRefBatchRequest echoGitRef(@RequestBody GitRefBatchRequest body) {
            return body;
        }

        @PostMapping("/api/snapshot/echo-cluster")
        public ClusterCheckRequest echoCluster(@RequestBody ClusterCheckRequest body) {
            return body;
        }

        @PostMapping("/api/snapshot/echo-map")
        public Map<String, Object> echoMap(@RequestBody Map<String, Object> body) {
            Map<String, Object> types = new LinkedHashMap<>();
            body.forEach((k, v) -> types.put(k, v == null ? "null" : v.getClass().getSimpleName()));
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("body", body);
            out.put("types", types);
            return out;
        }

        @GetMapping("/api/snapshot/fail/{kind}")
        public Object fail(@PathVariable String kind) {
            switch (kind) {
                case "business": throw new BusinessException("业务错误示例");
                case "notfound": throw new NotFoundException("对象不存在示例");
                case "denied": throw new AccessDeniedException("没有权限示例");
                case "illegal": throw new IllegalArgumentException("参数不合法示例");
                default: throw new IllegalStateException("内部错误示例");
            }
        }

        @GetMapping("/api/snapshot/param")
        public Object param(@RequestParam Long id) {
            return Map.of("id", id);
        }
    }

    enum MediaTypeKind { JSON, XML }

    @Autowired
    private WebApplicationContext context;

    @Test
    void apiJsonMatchesSnapshot() throws Exception {
        // BuildRequest.BuildParameters 的字段名和 getter 对不上（ENV、Service_Name 等），输出顺序每次启动可能不同
        SnapshotRecorder out = new SnapshotRecorder(MockMvcBuilders.webAppContextSetup(context).build(),
                "BuildRequest", "echo-build");

        for (Class<?> c : SnapshotFixtures.classesIn("com.opsflow.dao.model", "com.opsflow.api.dto")) {
            for (String variant : new String[]{"full", "empty"}) {
                out.record("GET " + c.getName() + " " + variant,
                        get("/api/snapshot/model/" + c.getName() + "/" + variant));
            }
        }
        out.record("GET values", get("/api/snapshot/values"));

        String[][] echoes = {
                {"echo-user", "{\"id\":7,\"username\":\"u\",\"zzUnknown\":1,\"extra\":{\"k\":\"v\"},\"enabled\":null}"},
                {"echo-user", "{}"},
                {"echo-build", "{\"pipelineId\":\"12\",\"params\":{\"a\":\"b\"},\"zzUnknown\":[1,2]}"},
                {"echo-build", "{\"pipelineId\":null}"},
                {"echo-rollback", "{}"},
                {"echo-retry", "{}"},
                {"echo-gitref", "{}"},
                {"echo-cluster", "{}"},
                {"echo-map", "{\"i\":1,\"l\":9007199254740993,\"d\":1.5,\"e\":1e2,\"s\":\"x\",\"b\":true,\"n\":null,"
                        + "\"a\":[1,\"2\"],\"o\":{\"x\":1}}"},
                {"echo-map", "{\"a\":1} trailing"},
                {"echo-map", "{\"a\":1,}"},
                {"echo-map", "not json"},
                {"echo-map", ""},
        };
        for (String[] e : echoes) {
            out.record("POST " + e[0] + " " + e[1],
                    post("/api/snapshot/" + e[0]).contentType(MediaType.APPLICATION_JSON).content(e[1]));
        }
        out.record("POST echo-map text/plain",
                post("/api/snapshot/echo-map").contentType(MediaType.TEXT_PLAIN).content("x"));

        for (String kind : new String[]{"business", "notfound", "denied", "illegal", "runtime"}) {
            out.record("GET fail " + kind, get("/api/snapshot/fail/" + kind));
        }
        out.record("GET param missing", get("/api/snapshot/param"));
        out.record("GET param mismatch", get("/api/snapshot/param").param("id", "abc"));
        out.record("POST on GET-only", post("/api/snapshot/values"));
        out.record("GET values Accept xml", get("/api/snapshot/values").accept(MediaType.APPLICATION_XML));

        // /error：容器转发过来的样子（状态码和原路径放在请求属性里）
        for (int status : new int[]{400, 401, 403, 404, 405, 500}) {
            out.record("GET /error " + status + " api",
                    get("/error").requestAttr(RequestDispatcher.ERROR_STATUS_CODE, status)
                            .requestAttr(RequestDispatcher.ERROR_REQUEST_URI, "/api/nope"));
        }
        out.record("GET /error 404 api accept html",
                get("/error").accept(MediaType.TEXT_HTML).requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 404)
                        .requestAttr(RequestDispatcher.ERROR_REQUEST_URI, "/api/nope"));

        out.compare(SNAPSHOT);
    }
}
