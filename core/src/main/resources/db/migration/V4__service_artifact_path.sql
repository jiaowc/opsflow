-- 后端构建在多模块仓库里选对 jar
--
-- 1. service.artifact_path：服务的「构建产物」，多模块仓库里本服务的模块目录（如 ruoyi-auth）或 jar 路径（可含 *）；
--    为空时自动选择
-- 2. 内置步骤「后端构建」（id=2）原来在整个仓库里挑最大的 jar 拷成 target/app.jar，多模块仓库（如 RuoYi-Cloud）
--    每个服务都拿到同一个。改为只执行 mvn，由平台按服务的「构建产物」收集 jar（步骤内容 collectArtifact）。
--    只在内容还是 1.0.0 原样时替换，改过的不动（升级说明里写了怎么手动换）
--
-- 回退：换回旧镜像即可，新列留着不影响；旧镜像不认识 collectArtifact，内置「后端构建」会只构建不拷 jar，
-- 要恢复原来的命令见 docs/UPGRADE.md。

ALTER TABLE `service`
  ADD COLUMN `artifact_path` varchar(300) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '构建产物：模块目录或 jar 路径，为空自动选择' AFTER `build_command`;

UPDATE `pipeline_step_def` SET `content_config` = '{\"buildCommand\": \"set -e; mvn clean package -DskipTests\", \"collectArtifact\": \"target/app.jar\"}',
  `description` = 'Maven 构建，产出 target/app.jar；多模块仓库在服务里填「构建产物」（模块目录或 jar 路径）'
  WHERE `id` = 2 AND `content_config` = '{\"buildCommand\": \"set -e; mvn clean package -DskipTests; mkdir -p target; JAR=$(find . -type f -path \'*/target/*.jar\' ! -name \'*-sources.jar\' ! -name \'*-javadoc.jar\' ! -name \'*-tests.jar\' ! -name \'*-test-sources.jar\' ! -name \'original-*.jar\' -printf \'%s\\\\t%p\\\\n\' | sort -nr | head -1 | cut -f2-); test -n \\\"$JAR\\\"; cp -f \\\"$JAR\\\" target/app.jar; echo \\\"选用 jar: $JAR -> target/app.jar\\\"; ls -lh target/app.jar\"}';
