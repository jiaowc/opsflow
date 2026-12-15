package com.opsflow.integration.pipeline;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * 「后端构建」收集产物：在构建节点上把本服务的 jar 拷成 target/app.jar。
 * <p>以前内置步骤在整个仓库里挑最大的 jar，多模块仓库（如 RuoYi-Cloud 的 7 个服务）每个服务都拿到同一个。
 * 这里生成的命令真的用 /bin/sh 在临时目录里跑一遍。</p>
 */
class ArtifactCollectorTest {

    private static final String OUT = "target/app.jar";

    @TempDir
    Path repo;

    @BeforeEach
    void requireShell() {
        assumeTrue(Files.isExecutable(Path.of("/bin/sh")), "需要 /bin/sh");
    }

    // ---------- 字段校验 ----------

    @Test
    void artifactPathIsTrimmedAndBlankMeansAuto() {
        assertNull(ArtifactCollector.normalizeArtifactPath(null));
        assertNull(ArtifactCollector.normalizeArtifactPath("   "));
        assertEquals("ruoyi-auth", ArtifactCollector.normalizeArtifactPath(" ruoyi-auth "));
        assertEquals("ruoyi-modules/ruoyi-system", ArtifactCollector.normalizeArtifactPath("ruoyi-modules/ruoyi-system/"));
        assertEquals("ruoyi-modules/ruoyi-system/target/*.jar",
                ArtifactCollector.normalizeArtifactPath("ruoyi-modules/ruoyi-system/target/*.jar"));
    }

    @Test
    void artifactPathRejectsValuesThatCouldEscapeTheRepoOrChangeTheCommand() {
        for (String bad : Arrays.asList("/opt/app.jar", "../other/target/a.jar", "a/../../b", "a b",
                "a;rm -rf ~", "$(id)", "a`id`", "a\"b", "a'b", "a\\b", "~/x", "a\nb")) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> ArtifactCollector.normalizeArtifactPath(bad), bad);
            assertTrue(e.getMessage().startsWith("构建产物"), e.getMessage());
        }
        StringBuilder tooLong = new StringBuilder();
        for (int i = 0; i < 301; i++) {
            tooLong.append('a');
        }
        assertThrows(IllegalArgumentException.class, () -> ArtifactCollector.normalizeArtifactPath(tooLong.toString()));
    }

    @Test
    void outputMustBeAPlainRelativeJarPath() {
        assertEquals(OUT, ArtifactCollector.normalizeOutput(" target/app.jar "));
        for (String bad : Arrays.asList("", "  ", "/tmp/app.jar", "../app.jar", "target/*.jar", "target/app", "a b.jar")) {
            assertThrows(IllegalArgumentException.class, () -> ArtifactCollector.normalizeOutput(bad), bad);
        }
    }

    // ---------- 没填「构建产物」：自动选择 ----------

    @Test
    void singleModuleUsesItsOnlyJar() throws Exception {
        jar("target/demo-1.0.jar", true);
        jar("target/demo-1.0-sources.jar", false);
        jar("target/original-demo-1.0.jar", false);

        Run run = collect(null);

        assertEquals(0, run.exit, run.output);
        assertSameJar("target/demo-1.0.jar");
        assertTrue(run.output.contains("选用 jar: target/demo-1.0.jar -> target/app.jar"), run.output);
    }

    @Test
    void singleCandidateIsUsedEvenIfItIsNotExecutable() throws Exception {
        jar("target/plain-1.0.jar", false);

        Run run = collect(null);

        assertEquals(0, run.exit, run.output);
        assertSameJar("target/plain-1.0.jar");
    }

    @Test
    void multiModuleWithOneApplicationPicksTheExecutableJar() throws Exception {
        jar("demo-common/target/demo-common-1.0.jar", false);
        jar("demo-api/target/demo-api-1.0.jar", false);
        jarWithManifestMainClass("demo-app/target/demo-app-1.0.jar");

        Run run = collect(null);

        assertEquals(0, run.exit, run.output);
        assertSameJar("demo-app/target/demo-app-1.0.jar");
    }

    @Test
    void severalExecutableJarsWithoutArtifactPathFailWithTheCandidates() throws Exception {
        ruoyiLikeRepo();

        Run run = collect(null);

        assertEquals(1, run.exit, run.output);
        String error = ArtifactCollector.extractError(run.output);
        assertTrue(error.startsWith("仓库里有 3 个可运行的 jar："), error);
        assertTrue(error.contains("ruoyi-auth/target/ruoyi-auth.jar"), error);
        assertTrue(error.contains("ruoyi-modules/ruoyi-system/target/ruoyi-modules-system.jar"), error);
        assertTrue(error.contains("构建产物"), error);
        assertFalse(Files.exists(repo.resolve(OUT)), "选不出来时不能留下 app.jar");
    }

    @Test
    void severalPlainJarsWithoutArtifactPathFail() throws Exception {
        jar("a/target/a.jar", false);
        jar("b/target/b.jar", false);

        Run run = collect(null);

        assertEquals(1, run.exit, run.output);
        String error = ArtifactCollector.extractError(run.output);
        assertTrue(error.startsWith("仓库里有 2 个 jar，但都不是可运行的 jar"), error);
        assertTrue(error.contains("a/target/a.jar") && error.contains("b/target/b.jar"), error);
    }

    @Test
    void noJarAtAllFails() throws Exception {
        Files.createDirectories(repo.resolve("target/classes"));

        Run run = collect(null);

        assertEquals(1, run.exit, run.output);
        assertTrue(ArtifactCollector.extractError(run.output).startsWith("没有找到构建产物"), run.output);
    }

    @Test
    void previousOutputAndDockerContextAreNotCandidates() throws Exception {
        jar("app/target/app-1.0.jar", true);
        jar("target/app.jar", true);
        jar("target/docker-context/app.jar", true);

        Run run = collect(null);

        assertEquals(0, run.exit, run.output);
        assertSameJar("app/target/app-1.0.jar");
    }

    @Test
    void longCandidateListIsShortened() throws Exception {
        for (int i = 1; i <= 12; i++) {
            jar("m" + i + "/target/m" + i + ".jar", true);
        }

        Run run = collect(null);

        String error = ArtifactCollector.extractError(run.output);
        assertTrue(error.contains("等 12 个"), error);
        assertFalse(error.contains("m9/target/m9.jar"), "只列前 10 个（按路径排序）: " + error);
    }

    @Test
    void springBootJarIsRecognizedWithoutUnzipOrJar() throws Exception {
        Path bin = toolsWithoutUnzipAndJar();
        jar("a/target/a.jar", true);
        jar("b/target/b.jar", false);

        Run run = collect(null, bin, null);

        assertEquals(0, run.exit, run.output);
        assertSameJar("a/target/a.jar");
    }

    @Test
    void withoutUnzipOrJarPlainJarsFailButASingleOneIsStillUsed() throws Exception {
        Path bin = toolsWithoutUnzipAndJar();
        jarWithManifestMainClass("a/target/a.jar");
        jar("b/target/b.jar", false);

        Run run = collect(null, bin, null);

        assertEquals(1, run.exit, run.output);
        String error = ArtifactCollector.extractError(run.output);
        assertTrue(error.contains("没有 unzip 或 jar 命令"), error);
        assertTrue(error.contains("a/target/a.jar") && error.contains("b/target/b.jar"), error);

        Files.delete(repo.resolve("b/target/b.jar"));
        Run single = collect(null, bin, null);
        assertEquals(0, single.exit, single.output);
        assertSameJar("a/target/a.jar");
    }

    @Test
    void jarFromJavaHomeReadsTheManifestWhenItIsNotOnPath() throws Exception {
        Path javaHome = Path.of(System.getProperty("java.home"));
        assumeTrue(Files.isExecutable(javaHome.resolve("bin/jar")), "需要 JDK 的 jar 命令");
        Path bin = toolsWithoutUnzipAndJar();
        jarWithManifestMainClass("app/target/app-1.0.jar");
        jar("lib/target/lib-1.0.jar", false);

        Run run = collect(null, bin, javaHome);

        assertEquals(0, run.exit, run.output);
        assertSameJar("app/target/app-1.0.jar");
    }

    // ---------- 填了模块目录 ----------

    @Test
    void moduleDirectoryPicksThatModulesJar() throws Exception {
        ruoyiLikeRepo();

        Run run = collect("ruoyi-modules/ruoyi-system");

        assertEquals(0, run.exit, run.output);
        assertSameJar("ruoyi-modules/ruoyi-system/target/ruoyi-modules-system.jar");
    }

    @Test
    void moduleDirectoryIgnoresSourcesAndOriginalJars() throws Exception {
        jar("ruoyi-auth/target/ruoyi-auth.jar", true);
        jar("ruoyi-auth/target/ruoyi-auth-sources.jar", false);
        jar("ruoyi-auth/target/ruoyi-auth-javadoc.jar", false);
        jar("ruoyi-auth/target/original-ruoyi-auth.jar", false);

        Run run = collect("ruoyi-auth");

        assertEquals(0, run.exit, run.output);
        assertSameJar("ruoyi-auth/target/ruoyi-auth.jar");
    }

    @Test
    void missingModuleDirectoryFails() throws Exception {
        ruoyiLikeRepo();

        Run run = collect("ruoyi-gateway");

        assertEquals(1, run.exit, run.output);
        assertTrue(ArtifactCollector.extractError(run.output).startsWith("构建产物「ruoyi-gateway」目录不存在"),
                run.output);
    }

    @Test
    void moduleDirectoryWithoutJarFails() throws Exception {
        Files.createDirectories(repo.resolve("ruoyi-api/target/classes"));

        Run run = collect("ruoyi-api");

        assertEquals(1, run.exit, run.output);
        String error = ArtifactCollector.extractError(run.output);
        assertTrue(error.startsWith("构建产物「ruoyi-api」下没有找到 jar（查找 ruoyi-api/target/*.jar）"), error);
    }

    @Test
    void moduleDirectoryWithSeveralJarsFails() throws Exception {
        jar("svc/target/svc.jar", true);
        jar("svc/target/svc-exec.jar", true);

        Run run = collect("svc");

        assertEquals(1, run.exit, run.output);
        String error = ArtifactCollector.extractError(run.output);
        assertTrue(error.startsWith("构建产物「svc」匹配到 2 个 jar："), error);
        assertTrue(error.contains("请写到具体文件"), error);
    }

    // ---------- 填了 jar 路径 ----------

    @Test
    void exactJarPathIsUsed() throws Exception {
        ruoyiLikeRepo();

        Run run = collect("ruoyi-auth/target/ruoyi-auth.jar");

        assertEquals(0, run.exit, run.output);
        assertSameJar("ruoyi-auth/target/ruoyi-auth.jar");
    }

    @Test
    void wildcardJarPathMustMatchExactlyOne() throws Exception {
        jar("svc/target/svc-1.0.jar", true);
        jar("svc/target/svc-1.0-sources.jar", false);

        Run ok = collect("svc/target/*.jar");
        assertEquals(0, ok.exit, ok.output);
        assertSameJar("svc/target/svc-1.0.jar");

        jar("svc/target/svc-1.0-exec.jar", true);
        Run two = collect("svc/target/*.jar");
        assertEquals(1, two.exit, two.output);
        assertTrue(ArtifactCollector.extractError(two.output).startsWith("构建产物「svc/target/*.jar」匹配到 2 个 jar："),
                two.output);
    }

    @Test
    void jarPathMatchingNothingFails() throws Exception {
        Files.createDirectories(repo.resolve("svc/target"));

        Run run = collect("svc/target/*.jar");

        assertEquals(1, run.exit, run.output);
        assertTrue(ArtifactCollector.extractError(run.output).startsWith("构建产物「svc/target/*.jar」没有匹配到文件"),
                run.output);
    }

    @Test
    void artifactPathEqualToOutputIsKept() throws Exception {
        jar("target/app.jar", true);

        Run run = collect("target/app.jar");

        assertEquals(0, run.exit, run.output);
        assertTrue(Files.exists(repo.resolve(OUT)));
    }

    // ---------- 错误提取 ----------

    @Test
    void extractErrorReadsTheMarkedLine() {
        assertNull(ArtifactCollector.extractError(null));
        assertNull(ArtifactCollector.extractError("BUILD SUCCESS\n"));
        assertEquals("没有找到构建产物",
                ArtifactCollector.extractError("x\n" + ArtifactCollector.ERROR_MARK + "没有找到构建产物\n"));
    }

    // ---------- 工具 ----------

    private void ruoyiLikeRepo() throws IOException {
        jar("ruoyi-common/ruoyi-common-core/target/ruoyi-common-core.jar", false);
        jar("ruoyi-auth/target/ruoyi-auth.jar", true);
        jar("ruoyi-gateway-x/target/ruoyi-gateway.jar", true);
        jar("ruoyi-modules/ruoyi-system/target/ruoyi-modules-system.jar", true);
    }

    /** executable=true 时带 BOOT-INF/（Spring Boot fat jar），否则是普通库 jar；不同 jar 内容不同 */
    private void jar(String path, boolean executable) throws IOException {
        Path file = repo.resolve(path);
        Files.createDirectories(file.getParent());
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file))) {
            zip.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"));
            zip.write("Manifest-Version: 1.0\n".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry(executable ? "BOOT-INF/classes/" + path + ".txt" : "lib/" + path + ".txt"));
            zip.write(path.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
    }

    private void jarWithManifestMainClass(String path) throws IOException {
        Path file = repo.resolve(path);
        Files.createDirectories(file.getParent());
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file))) {
            zip.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"));
            zip.write("Manifest-Version: 1.0\nMain-Class: demo.App\n".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
    }

    private void assertSameJar(String expected) throws IOException {
        Path out = repo.resolve(OUT);
        assertTrue(Files.exists(out), "应产出 " + OUT);
        assertArrayEquals(Files.readAllBytes(repo.resolve(expected)), Files.readAllBytes(out),
                "target/app.jar 应是 " + expected);
    }

    /** 只放命令要用的工具，不放 unzip 和 jar */
    private Path toolsWithoutUnzipAndJar() throws IOException {
        Path bin = Files.createTempDirectory("opsflow-tools");
        for (String tool : Arrays.asList("find", "awk", "grep", "sed", "sort", "cp", "mkdir", "ls", "dirname", "cat", "head",
                "mktemp", "rm")) {
            Path found = which(tool);
            assumeTrue(found != null, "找不到 " + tool);
            Files.createSymbolicLink(bin.resolve(tool), found);
        }
        return bin;
    }

    private static Path which(String tool) {
        for (String dir : Arrays.asList("/usr/bin", "/bin", "/usr/local/bin", "/opt/homebrew/bin")) {
            Path p = Path.of(dir, tool);
            if (Files.isExecutable(p)) {
                return p;
            }
        }
        return null;
    }

    private Run collect(String artifactPath) throws Exception {
        return collect(artifactPath, null, null);
    }

    /**
     * @param pathOverride 不为 null 时只用这个目录里的工具（模拟构建节点没装 unzip、jar 不在 PATH 上）
     * @param javaHome     设给命令的 JAVA_HOME；pathOverride 不为 null 时没传就去掉 JAVA_HOME
     */
    private Run collect(String artifactPath, Path pathOverride, Path javaHome) throws Exception {
        String command = ArtifactCollector.buildCommand(ArtifactCollector.normalizeArtifactPath(artifactPath), OUT);
        if (!OUT.equals(artifactPath)) {
            // 每次从没有 app.jar 开始，看清这次选了谁（构建产物就是输出文件本身时保留）
            Files.deleteIfExists(repo.resolve(OUT));
        }
        List<String> cmd = Arrays.asList("/bin/sh", "-c", command);
        ProcessBuilder pb = new ProcessBuilder(cmd).directory(repo.toFile()).redirectErrorStream(true);
        if (pathOverride != null) {
            pb.environment().put("PATH", pathOverride.toString());
            pb.environment().remove("JAVA_HOME");
        }
        if (javaHome != null) {
            pb.environment().put("JAVA_HOME", javaHome.toString());
        }
        Process process = pb.start();
        try (OutputStream ignored = process.getOutputStream()) {
            // 不需要输入
        }
        String output = read(process.getInputStream());
        assertTrue(process.waitFor(30, TimeUnit.SECONDS), "命令超时");
        return new Run(process.exitValue(), output);
    }

    private static String read(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        in.transferTo(buf);
        return buf.toString(StandardCharsets.UTF_8);
    }

    private static final class Run {
        final int exit;
        final String output;

        Run(int exit, String output) {
            this.exit = exit;
            this.output = output;
        }
    }
}
