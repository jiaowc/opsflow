package com.opsflow.integration.pipeline;

import com.opsflow.api.dto.TemplateVariableCheckDTO;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Deployment / Service 模版保存前的 YAML 结构检查：写错了要在保存时拦下，而不是到部署时才失败。
 */
class PipelineTemplateStructureCheckerTest {

    private static final String DEPLOYMENT = String.join("\n",
            "apiVersion: apps/v1",
            "kind: Deployment",
            "metadata:",
            "  name: ${serviceName}",
            "  namespace: ${namespace}",
            "spec:",
            "  replicas: 1",
            "  template:",
            "    spec:",
            "      containers:",
            "      - name: ${serviceName}",
            "        image: ${image}",
            "        ports:",
            "        - containerPort: ${servicePort}",
            "        env:",
            "        - name: JAVA_OPTS",
            "          value: ${JAVA_OPTS}",
            "");

    private static final String SERVICE = String.join("\n",
            "apiVersion: v1",
            "kind: Service",
            "metadata:",
            "  name: ${serviceName}-svc",
            "spec:",
            "  type: ${serviceType}",
            "  ports:",
            "  - port: ${servicePort}",
            "    targetPort: ${servicePort}",
            "");

    private static List<TemplateVariableCheckDTO.StructureError> check(String type, String content) {
        return PipelineTemplateStructureChecker.check(type, content);
    }

    @Test
    void validDeploymentAndServicePass() {
        assertTrue(check("deployment", DEPLOYMENT).isEmpty(), check("deployment", DEPLOYMENT).toString());
        assertTrue(check("service", SERVICE).isEmpty(), check("service", SERVICE).toString());
    }

    @Test
    void defaultTemplatesShippedWithTheProductPass() {
        // 默认数据里的 Deployment 模版带注释和多层缩进，必须能通过
        String content = DEPLOYMENT + "        # readinessProbe:\n        #   httpGet:\n        resources:\n          limits:\n            cpu: \"1000m\"\n";
        assertTrue(check("deployment", content).isEmpty(), check("deployment", content).toString());
    }

    @Test
    void yamlSyntaxErrorReportsLineAndReason() {
        String content = String.join("\n",
                "apiVersion: apps/v1",
                "kind: Deployment",
                "metadata:",
                "  name: ${serviceName}",
                " namespace: ${namespace}",
                "spec: {}");
        List<TemplateVariableCheckDTO.StructureError> errors = check("deployment", content);
        assertEquals(1, errors.size(), errors.toString());
        assertEquals(Integer.valueOf(5), errors.get(0).getLine());
        assertTrue(errors.get(0).getMessage().startsWith("YAML 格式错误"), errors.get(0).getMessage());
    }

    @Test
    void tabIndentationIsReported() {
        String content = "apiVersion: v1\nkind: Service\nmetadata:\n\tname: a\n";
        List<TemplateVariableCheckDTO.StructureError> errors = check("service", content);
        assertEquals(1, errors.size(), errors.toString());
        assertEquals(Integer.valueOf(4), errors.get(0).getLine());
    }

    @Test
    void platformVariablesAreReplacedBeforeParsing() {
        // ${servicePort} 直接写在流式写法里，不替换的话 { } 会被当成 YAML 语法
        String content = "apiVersion: v1\nkind: Service\nmetadata: {name: ${serviceName}}\nspec:\n  ports: [{port: ${servicePort}}]\n";
        assertTrue(check("service", content).isEmpty(), check("service", content).toString());
    }

    @Test
    void missingApiVersionKindOrNameAreReported() {
        List<TemplateVariableCheckDTO.StructureError> errors = check("deployment",
                "kind: Deployment\nmetadata:\n  labels:\n    app: x\nspec: {}\n");
        assertEquals(2, errors.size(), errors.toString());
        assertTrue(errors.get(0).getMessage().contains("apiVersion"), errors.toString());
        assertTrue(errors.get(1).getMessage().contains("metadata.name"), errors.toString());
        assertEquals(Integer.valueOf(2), errors.get(1).getLine());

        errors = check("service", "apiVersion: v1\nmetadata:\n  name: a\n");
        assertEquals(1, errors.size(), errors.toString());
        assertTrue(errors.get(0).getMessage().contains("kind"), errors.toString());
    }

    @Test
    void kindMustMatchTemplateType() {
        List<TemplateVariableCheckDTO.StructureError> errors = check("deployment",
                DEPLOYMENT.replace("kind: Deployment", "kind: StatefulSet"));
        assertEquals(1, errors.size(), errors.toString());
        assertEquals(Integer.valueOf(2), errors.get(0).getLine());
        assertTrue(errors.get(0).getMessage().contains("StatefulSet"), errors.toString());
        assertTrue(errors.get(0).getMessage().contains("Deployment"), errors.toString());

        errors = check("service", SERVICE.replace("kind: Service", "kind: service"));
        assertEquals(1, errors.size(), errors.toString());
    }

    @Test
    void multiDocumentWithMatchingKindPasses() {
        // 部署时按多文档应用：Deployment 加 ConfigMap 放一个模版里；开头、中间的空文档跳过
        String content = "---\n" + DEPLOYMENT + "---\n---\napiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: ${serviceName}-config\ndata:\n  a: b\n";
        assertTrue(check("deployment", content).isEmpty(), check("deployment", content).toString());
    }

    @Test
    void multiDocumentWithoutMatchingKindIsReported() {
        String content = "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: a\n---\napiVersion: networking.k8s.io/v1\nkind: Ingress\nmetadata:\n  name: b\n";
        List<TemplateVariableCheckDTO.StructureError> errors = check("service", content);
        assertEquals(1, errors.size(), errors.toString());
        assertEquals(Integer.valueOf(2), errors.get(0).getLine());
        assertTrue(errors.get(0).getMessage().contains("kind: Service"), errors.toString());
    }

    @Test
    void everyDocumentNeedsApiVersionKindAndName() {
        String content = SERVICE + "---\napiVersion: v1\nkind: ConfigMap\nmetadata:\n  labels: {}\n";
        List<TemplateVariableCheckDTO.StructureError> errors = check("service", content);
        assertEquals(1, errors.size(), errors.toString());
        assertTrue(errors.get(0).getMessage().contains("metadata.name"), errors.toString());
        assertEquals(Integer.valueOf(13), errors.get(0).getLine());
    }

    @Test
    void contentWithOnlyCommentsIsReported() {
        List<TemplateVariableCheckDTO.StructureError> errors = check("service", "# 只有注释\n\n");
        assertEquals(1, errors.size(), errors.toString());
        assertNull(errors.get(0).getLine());
    }

    @Test
    void topLevelListIsReported() {
        List<TemplateVariableCheckDTO.StructureError> errors = check("service", "- apiVersion: v1\n  kind: Service\n");
        assertEquals(1, errors.size(), errors.toString());
        assertEquals(Integer.valueOf(1), errors.get(0).getLine());
    }

    @Test
    void emptyContentAndOtherTypesAreNotChecked() {
        assertTrue(check("deployment", null).isEmpty());
        assertTrue(check("deployment", "  ").isEmpty());
        assertTrue(check("unknown", "::: not yaml").isEmpty());
    }

    @Test
    void describeGivesOneLineReasonForSaveRejection() {
        List<TemplateVariableCheckDTO.StructureError> errors = check("deployment",
                DEPLOYMENT.replace("kind: Deployment", "kind: StatefulSet"));
        String message = PipelineTemplateStructureChecker.describe("deployment", errors);
        assertTrue(message.startsWith("Deployment 模版内容有误：第 2 行"), message);
    }
}
