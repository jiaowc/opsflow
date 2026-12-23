package com.opsflow.web.controller;

import com.opsflow.common.exception.NotFoundException;
import com.opsflow.api.dto.PipelineTemplateDTO;
import com.opsflow.api.dto.TemplateVariableCheckDTO;
import com.opsflow.service.PipelineTemplateService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import com.opsflow.web.security.RequiresPermission;

/**
 * Pipeline 模版管理（Dockerfile / Deployment / Service）
 */
@RequiresPermission("pipeline_config:manage")
@RestController
@RequestMapping("/api/pipeline-template")
public class PipelineTemplateController {

    @Autowired
    private PipelineTemplateService pipelineTemplateService;

    @PostMapping("/create")
    public PipelineTemplateDTO create(@RequestBody PipelineTemplateDTO request) {
        return pipelineTemplateService.create(request);
    }

    @GetMapping("/list")
    public List<PipelineTemplateDTO> list(@RequestParam(required = false) String type) {
        return pipelineTemplateService.list(type);
    }

    @GetMapping("/{id}")
    public PipelineTemplateDTO get(@PathVariable Long id) {
        // service 的 getById 查不到时返回 null，在接口层转成 404
        PipelineTemplateDTO dto = pipelineTemplateService.getById(id);
        if (dto == null) {
            throw new NotFoundException("模版不存在");
        }
        return dto;
    }

    @PutMapping("/{id}")
    public PipelineTemplateDTO update(@PathVariable Long id, @RequestBody PipelineTemplateDTO request) {
        return pipelineTemplateService.update(id, request);
    }

    @DeleteMapping("/{id}")
    public boolean delete(@PathVariable Long id) {
        return pipelineTemplateService.delete(id);
    }

    /**
     * 保存前检查模版里的 ${变量} 写法，只检查不保存。
     */
    @PostMapping("/check-variables")
    public TemplateVariableCheckDTO checkVariables(@RequestBody PipelineTemplateDTO request) {
        return pipelineTemplateService.checkVariables(request);
    }
}
