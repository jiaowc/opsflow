package com.opsflow.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.opsflow.api.dto.PipelineTemplateDTO;
import com.opsflow.api.dto.TemplateVariableCheckDTO;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.common.exception.NotFoundException;
import com.opsflow.integration.pipeline.PipelineTemplateStructureChecker;
import com.opsflow.integration.pipeline.PipelineTemplateVariableChecker;
import com.opsflow.integration.pipeline.StepCommandVariables;
import com.opsflow.dao.mapper.PipelineTemplateMapper;
import com.opsflow.dao.model.PipelineTemplate;
import com.opsflow.service.PipelineTemplateService;
import com.opsflow.service.reference.ResourceDeletionGuard;
import com.opsflow.spi.ResourceReferenceChecker;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class PipelineTemplateServiceImpl implements PipelineTemplateService {

    private static final Set<String> SUPPORTED_TYPES = new HashSet<>(
            Arrays.asList("dockerfile", "deployment", "service"));

    @Autowired
    private PipelineTemplateMapper pipelineTemplateMapper;

    @Autowired
    private ResourceDeletionGuard deletionGuard;

    @Override
    public PipelineTemplateDTO create(PipelineTemplateDTO request) {
        validate(request);
        PipelineTemplate entity = toEntity(request);
        entity.setStatus(request.getStatus() != null ? request.getStatus() : 1);
        entity.setCreateTime(LocalDateTime.now());
        entity.setUpdateTime(LocalDateTime.now());
        pipelineTemplateMapper.insert(entity);
        return toDto(entity);
    }

    @Override
    public List<PipelineTemplateDTO> list(String type) {
        QueryWrapper<PipelineTemplate> wrapper = new QueryWrapper<>();
        if (type != null && !type.trim().isEmpty()) {
            wrapper.eq("type", type.trim().toLowerCase());
        }
        wrapper.orderByDesc("create_time");
        return pipelineTemplateMapper.selectList(wrapper).stream()
                .map(this::toDto)
                .collect(Collectors.toList());
    }

    @Override
    public PipelineTemplateDTO getById(Long id) {
        PipelineTemplate entity = pipelineTemplateMapper.selectById(id);
        if (entity == null) {
            return null;
        }
        return toDto(entity);
    }

    @Override
    public PipelineTemplateDTO update(Long id, PipelineTemplateDTO request) {
        PipelineTemplate entity = pipelineTemplateMapper.selectById(id);
        if (entity == null) {
            throw new NotFoundException("模版不存在");
        }
        // 类型不能改，按库里的类型校验（以前按请求里的类型校验，请求不带类型或带错类型时会误判）
        if (entity.getType() != null && !entity.getType().trim().isEmpty()) {
            request.setType(entity.getType());
        }
        validate(request);
        BeanUtils.copyProperties(request, entity, "id", "createTime", "type");
        entity.setName(request.getName().trim());
        entity.setUpdateTime(LocalDateTime.now());
        pipelineTemplateMapper.updateById(entity);
        return toDto(entity);
    }

    @Override
    public boolean delete(Long id) {
        // 被步骤引用时拒绝：否则构建会悄悄改用步骤里缓存的旧正文或仓库里的文件
        deletionGuard.assertDeletable(ResourceReferenceChecker.PIPELINE_ITEM_TEMPLATE, id);
        return pipelineTemplateMapper.deleteById(id) > 0;
    }

    @Override
    public TemplateVariableCheckDTO checkVariables(PipelineTemplateDTO request) {
        if (request == null || request.getType() == null
                || !(SUPPORTED_TYPES.contains(request.getType().trim().toLowerCase())
                        || StepCommandVariables.isCommandType(request.getType().trim().toLowerCase()))) {
            throw new BusinessException("模版类型无效");
        }
        TemplateVariableCheckDTO result = PipelineTemplateVariableChecker.check(request.getType(), request.getContent());
        // 结构错误是硬错误：和变量写法提示一起返回，blocked 告诉前端不能确认后跳过
        result.setErrors(new ArrayList<>(PipelineTemplateStructureChecker.check(request.getType(), request.getContent())));
        result.setBlocked(!result.getErrors().isEmpty());
        result.setPassed(result.isPassed() && !result.isBlocked());
        return result;
    }

    private void validate(PipelineTemplateDTO request) {
        if (request.getName() == null || request.getName().trim().isEmpty()) {
            throw new BusinessException("模版名称不能为空");
        }
        if (request.getType() == null || !SUPPORTED_TYPES.contains(request.getType().trim().toLowerCase())) {
            throw new BusinessException("模版类型无效");
        }
        if (request.getContent() == null || request.getContent().trim().isEmpty()) {
            throw new BusinessException("模版内容不能为空");
        }
        String type = request.getType().trim().toLowerCase();
        if ("dockerfile".equals(type) && (request.getBaseImage() == null || request.getBaseImage().trim().isEmpty())) {
            throw new BusinessException("Dockerfile 模版需填写基础镜像");
        }
        if ("service".equals(type) && (request.getServiceType() == null || request.getServiceType().trim().isEmpty())) {
            throw new BusinessException("Service 模版需选择服务类型");
        }
        // 结构写错了部署一定失败，保存时直接拒绝（只在新建、编辑时检查，库里已有的模版不受影响）
        String structureError = PipelineTemplateStructureChecker.rejectReason(type, request.getContent());
        if (structureError != null) {
            throw new BusinessException(structureError);
        }
        if (request.getBaseImage() != null) {
            request.setBaseImage(request.getBaseImage().trim());
        }
        if (request.getServiceType() != null) {
            request.setServiceType(request.getServiceType().trim());
        }
    }

    private PipelineTemplate toEntity(PipelineTemplateDTO request) {
        PipelineTemplate entity = new PipelineTemplate();
        BeanUtils.copyProperties(request, entity);
        entity.setType(request.getType().trim().toLowerCase());
        entity.setName(request.getName().trim());
        if (request.getDescription() != null) {
            entity.setDescription(request.getDescription().trim());
        }
        return entity;
    }

    private PipelineTemplateDTO toDto(PipelineTemplate entity) {
        PipelineTemplateDTO dto = new PipelineTemplateDTO();
        BeanUtils.copyProperties(entity, dto);
        return dto;
    }
}
