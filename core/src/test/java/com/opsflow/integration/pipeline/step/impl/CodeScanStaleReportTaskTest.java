package com.opsflow.integration.pipeline.step.impl;

import com.opsflow.dao.mapper.ComponentMapper;
import com.opsflow.dao.model.Component;
import com.opsflow.integration.credential.ComponentAuthResolver;
import com.opsflow.integration.credential.ResolvedAuth;
import com.opsflow.integration.pipeline.NodeCommandHelper;
import com.opsflow.integration.pipeline.PipelineExecutionContext;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 代码扫描实测 S2：工作目录跨构建保留，上一次扫描留下的 report-task.txt 会被本次读到，
 * 本次失败或没扫描时卡片仍显示上一次的项目和「在 SonarQube 中查看」链接。
 * 修法：扫描命令执行前，在工作目录里删掉扫描器写 report-task.txt 的三个固定位置（Maven / Gradle / sonar-scanner）。
 */
class CodeScanStaleReportTaskTest {

    /** 删除语句的开头（命令里还有 ShellSecrets 清理临时文件的 rm -f，要区分开） */
    private static final String CLEANUP_START = "rm -f " + CodeScanStepExecutor.REPORT_TASK_FILES.get(0);
    private static final String MVN = "mvn -B verify sonar:sonar -Dsonar.host.url=${sonarHostUrl} -Dsonar.projectKey=${serviceName}";

    private CodeScanStepExecutor executor;
    private NodeCommandHelper node;

    @BeforeEach
    void setUp() {
        executor = MockInjector.inject(new CodeScanStepExecutor());
        node = MockInjector.field(executor, "nodeCommandHelper");
        ComponentMapper componentMapper = MockInjector.field(executor, "componentMapper");
        ComponentAuthResolver authResolver = MockInjector.field(executor, "componentAuthResolver");
        Component component = new Component();
        component.setId(5L);
        component.setType("sonarqube");
        component.setStatus(1);
        component.setUrl("http://sonar.example.com:9000");
        when(componentMapper.selectById(5L)).thenReturn(component);
        ResolvedAuth auth = new ResolvedAuth();
        auth.setAuthType("token");
        Map<String, String> config = new HashMap<>();
        config.put("token", "squ_0123456789abcdef");
        auth.setAuthConfig(config);
        when(authResolver.resolve(component)).thenReturn(auth);
        when(node.runOnBuildNode(any(PipelineExecutionContext.class), anyString(), anyString(), anyCollection()))
                .thenReturn(StepTestSupport.failed(1, "[ERROR] COMPILATION ERROR", null));
        when(node.captureOnBuildNode(any(PipelineExecutionContext.class), contains("report-task.txt"), anyString()))
                .thenReturn(StepTestSupport.ok(""));
    }

    private String sentCommand() {
        executor.execute("code_scan", StepTestSupport.params("componentId", "5", "scanCommand", MVN), StepTestSupport.context());
        ArgumentCaptor<String> cmd = ArgumentCaptor.forClass(String.class);
        verify(node).runOnBuildNode(any(PipelineExecutionContext.class), cmd.capture(), anyString(), anyCollection());
        return cmd.getValue();
    }

    @Test
    void removesStaleReportTaskFilesBeforeScanning() {
        String cmd = sentCommand();
        int rm = cmd.indexOf(CLEANUP_START);
        assertTrue(rm >= 0, "扫描前应删掉旧的 report-task.txt: " + cmd);
        assertTrue(rm < cmd.indexOf("mvn -B verify"), "删除要在扫描命令之前: " + cmd);
        for (String file : CodeScanStepExecutor.REPORT_TASK_FILES) {
            assertTrue(cmd.substring(rm, cmd.indexOf("mvn -B verify")).contains(file), "要删 " + file + ": " + cmd);
        }
    }

    /** 在真实 shell 里执行删除那段：只删三个 report-task.txt，同目录的其他文件和别处的同名文件不动 */
    @Test
    void cleanupOnlyTouchesTheThreeReportTaskFiles(@TempDir Path dir) throws Exception {
        String cmd = sentCommand();
        int rm = cmd.indexOf(CLEANUP_START);
        assertTrue(rm >= 0, cmd);
        String cleanup = cmd.substring(rm, cmd.indexOf(';', rm));
        for (String file : CodeScanStepExecutor.REPORT_TASK_FILES) {
            Path p = dir.resolve(file);
            Files.createDirectories(p.getParent());
            Files.write(p, "projectKey=old\n".getBytes(StandardCharsets.UTF_8));
        }
        Path keep = dir.resolve("target/sonar/other.txt");
        Files.write(keep, "x".getBytes(StandardCharsets.UTF_8));
        Path elsewhere = dir.resolve("module/target/sonar/report-task.txt");
        Files.createDirectories(elsewhere.getParent());
        Files.write(elsewhere, "x".getBytes(StandardCharsets.UTF_8));

        Process p = new ProcessBuilder("bash", "-c", cleanup).directory(dir.toFile()).start();
        assertTrue(p.waitFor(10, TimeUnit.SECONDS));
        assertEquals(0, p.exitValue());
        for (String file : CodeScanStepExecutor.REPORT_TASK_FILES) {
            assertFalse(Files.exists(dir.resolve(file)), "应已删除 " + file);
        }
        assertTrue(Files.exists(keep), "同目录的其他文件不能删");
        assertTrue(Files.exists(elsewhere), "子模块里的同名文件不在三个固定位置，不删");
    }
}
