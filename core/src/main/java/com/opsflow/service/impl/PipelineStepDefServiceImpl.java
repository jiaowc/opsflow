package com.opsflow.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opsflow.api.dto.PipelineStepDefDTO;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.common.exception.NotFoundException;
import com.opsflow.common.util.RequiredFields;
import com.opsflow.dao.mapper.PipelineStepDefMapper;
import com.opsflow.dao.model.PipelineStepDef;
import com.opsflow.integration.pipeline.StepDefaultTimeout;
import com.opsflow.integration.pipeline.PipelineTemplateStructureChecker;
import com.opsflow.service.PipelineStepDefService;
import com.opsflow.service.reference.ResourceDeletionGuard;
import com.opsflow.spi.ResourceReferenceChecker;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class PipelineStepDefServiceImpl implements PipelineStepDefService {

    @Autowired
    private PipelineStepDefMapper pipelineStepDefMapper;

    @Autowired
    private ResourceDeletionGuard deletionGuard;

    @Autowired
    private StepDefaultTimeout stepDefaultTimeout;

    @Autowired
    private com.opsflow.dao.mapper.ComponentMapper componentMapper;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Override
    public PipelineStepDefDTO create(PipelineStepDefDTO request) {
        validate(request);
        PipelineStepDef entity = new PipelineStepDef();
        BeanUtils.copyProperties(request, entity, "contentConfig");
        entity.setContentConfig(serializeContent(request.getContentConfig()));
        entity.setTimeoutSeconds(normalizeTimeoutSeconds(request.getTimeoutSeconds()));
        entity.setStatus(request.getStatus() != null ? request.getStatus() : 1);
        entity.setCreateTime(LocalDateTime.now());
        entity.setUpdateTime(LocalDateTime.now());
        pipelineStepDefMapper.insert(entity);
        return toDto(entity);
    }

    @Override
    public List<PipelineStepDefDTO> list(String phase, String stepType) {
        QueryWrapper<PipelineStepDef> wrapper = new QueryWrapper<>();
        if (phase != null && !phase.isEmpty()) {
            wrapper.eq("phase", phase);
        }
        if (stepType != null && !stepType.isEmpty()) {
            wrapper.eq("step_type", stepType);
        }
        wrapper.orderByDesc("create_time");
        return pipelineStepDefMapper.selectList(wrapper).stream().map(this::toDto).collect(Collectors.toList());
    }

    @Override
    public PipelineStepDefDTO getById(Long id) {
        PipelineStepDef entity = pipelineStepDefMapper.selectById(id);
        if (entity == null) {
            return null;
        }
        return toDto(entity);
    }

    @Override
    public PipelineStepDefDTO update(Long id, PipelineStepDefDTO request) {
        PipelineStepDef entity = pipelineStepDefMapper.selectById(id);
        if (entity == null) {
            throw new NotFoundException("步骤不存在");
        }
        validate(request);
        BeanUtils.copyProperties(request, entity, "id", "createTime", "contentConfig");
        entity.setContentConfig(serializeContent(request.getContentConfig()));
        entity.setTimeoutSeconds(normalizeTimeoutSeconds(request.getTimeoutSeconds()));
        entity.setUpdateTime(LocalDateTime.now());
        pipelineStepDefMapper.updateById(entity);
        return toDto(entity);
    }

    @Override
    public boolean delete(Long id) {
        // 被流水线模版引用时拒绝：否则那些流水线运行时会缺这一步
        deletionGuard.assertDeletable(ResourceReferenceChecker.STEP_DEF, id);
        return pipelineStepDefMapper.deleteById(id) > 0;
    }

    /** 各步骤类型必填的内容项，与步骤定义表单上带星号的字段一致（step-def.js stepContentFields 里 required: true 的项） */
    private static final Map<String, String[][]> REQUIRED_CONTENT = new java.util.HashMap<>();

    static {
        REQUIRED_CONTENT.put("build", new String[][]{{"buildCommand", "构建命令"}});
        REQUIRED_CONTENT.put("docker_build", new String[][]{
                {"dockerfileTemplateId", "Dockerfile 模版"}, {"dockerBuildCommand", "docker build 命令"}});
        REQUIRED_CONTENT.put("push_image", new String[][]{{"dockerPushCommand", "docker push 命令"}});
        REQUIRED_CONTENT.put("render_template", new String[][]{{"deploymentTemplateId", "Deployment 模版"}});
        REQUIRED_CONTENT.put("notify", new String[][]{{"message", "消息内容"}});
        REQUIRED_CONTENT.put("test", new String[][]{{"testCommand", "测试命令"}});
        REQUIRED_CONTENT.put("code_scan", new String[][]{{"componentId", "SonarQube 组件"}, {"scanCommand", "扫描命令"}});
    }

    private static final java.util.Set<String> TEST_CODE_SOURCES = java.util.Set.of("workspace", "git", "none");
    private static final java.util.Set<String> TEST_FAIL_MODES = java.util.Set.of("fail", "warn");

    /** 新建和修改都是整体提交，必填项缺了就拒绝；名称、类型、阶段保存 trim 后的值，内容项原样保存 */
    private void validate(PipelineStepDefDTO request) {
        request.setName(RequiredFields.requireText(request.getName(), "步骤名称"));
        request.setStepType(RequiredFields.requireText(request.getStepType(), "步骤类型"));
        request.setPhase(RequiredFields.requireText(request.getPhase(), "步骤阶段"));
        // 超时时间没带时按配置的默认超时（见 normalizeTimeoutSeconds）
        if (request.getTimeoutSeconds() != null && request.getTimeoutSeconds() < 1) {
            throw new BusinessException("超时时间不能小于1秒");
        }
        checkTemplateContent(request.getContentConfig());
        String[][] required = REQUIRED_CONTENT.get(request.getStepType());
        if (required != null) {
            Map<String, String> content = request.getContentConfig();
            for (String[] item : required) {
                if (content == null || !org.springframework.util.StringUtils.hasText(content.get(item[0]))) {
                    throw new BusinessException(item[1] + "不能为空");
                }
            }
        }
        validateQualitySteps(request.getStepType(), request.getPhase(), request.getContentConfig());
        if ("code_scan".equals(request.getStepType())) {
            checkSonarQubeComponent(request.getContentConfig().get("componentId"));
        }
    }

    /** 代码扫描选的组件要存在且是 SonarQube 类型（界面下拉只列 SonarQube，直接调接口时也拦住） */
    private void checkSonarQubeComponent(String componentIdRaw) {
        com.opsflow.dao.model.Component component = null;
        try {
            component = componentMapper.selectById(Long.valueOf(componentIdRaw.trim()));
        } catch (NumberFormatException e) {
            // 按不存在处理
        }
        if (component == null) {
            throw new BusinessException("SonarQube 组件不存在，请重新选择");
        }
        String type = component.getType() != null ? component.getType().trim() : "";
        if (!com.opsflow.integration.sonar.SonarQubeAuth.COMPONENT_TYPE.equalsIgnoreCase(type)) {
            throw new BusinessException("所选组件「" + component.getName() + "」不是 SonarQube 组件");
        }
    }

    /** 测试、代码扫描步骤的取值校验（与执行器的校验一致，保存时先拦住） */
    private static void validateQualitySteps(String stepType, String phase, Map<String, String> content) {
        Map<String, String> c = content != null ? content : java.util.Collections.emptyMap();
        if ("test".equals(stepType)) {
            String source = textOr(c.get("codeSource"), "workspace");
            if (!TEST_CODE_SOURCES.contains(source)) {
                throw new BusinessException("测试代码来源只能是 workspace、git 或 none");
            }
            if ("git".equals(source) && !org.springframework.util.StringUtils.hasText(c.get("testRepo"))) {
                throw new BusinessException("测试代码来源为测试仓库时，测试仓库地址不能为空");
            }
            if (!TEST_FAIL_MODES.contains(textOr(c.get("failMode"), "fail"))) {
                throw new BusinessException("测试不通过时的处理只能是 fail 或 warn");
            }
        } else if ("code_scan".equals(stepType) && !"ci".equalsIgnoreCase(phase)) {
            throw new BusinessException("代码扫描只能放在 CI 阶段");
        }
    }

    private static String textOr(String value, String defaultValue) {
        return org.springframework.util.StringUtils.hasText(value) ? value.trim().toLowerCase() : defaultValue;
    }

    /**
     * 步骤里自带的模版正文和模版管理一样做结构检查，写错了直接拒绝。
     */
    private void checkTemplateContent(Map<String, String> content) {
        String reason = PipelineTemplateStructureChecker.rejectReasonForStepContent(content);
        if (reason != null) {
            throw new BusinessException(reason);
        }
    }

    /** 没填超时按配置的默认超时（{@link StepDefaultTimeout}，默认 3600 秒）保存，填了的照原样 */
    private int normalizeTimeoutSeconds(Integer timeoutSeconds) {
        return StepDefaultTimeout.orDefault(stepDefaultTimeout, timeoutSeconds);
    }

    private String serializeContent(Map<String, String> contentConfig) {
        try {
            if (contentConfig == null || contentConfig.isEmpty()) {
                return "{}";
            }
            return objectMapper.writeValueAsString(contentConfig);
        } catch (Exception e) {
            // 序列化服务端拿到的 Map 失败属于服务端故障（500），不是调用方的错
            throw new IllegalStateException("保存步骤内容失败：服务端序列化出错", e);
        }
    }

    private PipelineStepDefDTO toDto(PipelineStepDef entity) {
        PipelineStepDefDTO dto = new PipelineStepDefDTO();
        BeanUtils.copyProperties(entity, dto, "contentConfig");
        try {
            if (entity.getContentConfig() != null && !entity.getContentConfig().isEmpty()) {
                dto.setContentConfig(objectMapper.readValue(
                        entity.getContentConfig(), new TypeReference<Map<String, String>>() {}));
            }
        } catch (Exception ignored) {
            // ignore parse error
        }
        return dto;
    }
}
