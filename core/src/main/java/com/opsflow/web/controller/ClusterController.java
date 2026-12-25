package com.opsflow.web.controller;

import com.opsflow.common.util.RequiredFields;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.opsflow.api.dto.ClusterCheckRequest;
import com.opsflow.common.exception.NotFoundException;
import com.opsflow.api.dto.ClusterCheckResultDTO;
import com.opsflow.api.dto.ClusterDTO;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.BuildNodeMapper;
import com.opsflow.dao.mapper.ClusterMapper;
import com.opsflow.dao.mapper.CredentialMapper;
import com.opsflow.dao.mapper.EnvMapper;
import com.opsflow.dao.model.BuildNode;
import com.opsflow.dao.model.Cluster;
import com.opsflow.dao.model.Credential;
import com.opsflow.dao.model.Env;
import com.opsflow.integration.pipeline.DeployTarget;
import com.opsflow.service.ClusterConnectivityService;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;
import com.opsflow.web.security.RequiresPermission;

/**
 * 集群管理控制器
 */
@RestController
@RequestMapping("/api/cluster")
public class ClusterController {

    @Autowired
    private ClusterMapper clusterMapper;

    @Autowired
    private EnvMapper envMapper;

    @Autowired
    private CredentialMapper credentialMapper;

    @Autowired
    private BuildNodeMapper buildNodeMapper;

    @Autowired
    private ClusterConnectivityService clusterConnectivityService;

    @RequiresPermission("cluster:manage")
    @PostMapping("/create")
    public ClusterDTO createCluster(@RequestBody ClusterDTO request) {
        assertClusterName(request.getName(), null);
        Cluster cluster = new Cluster();
        BeanUtils.copyProperties(request, cluster);
        cluster.setName(request.getName().trim());
        applyCredential(cluster, request.getCredentialId());
        applyConnectMode(cluster, request.getConnectMode() != null ? request.getConnectMode() : DeployTarget.MODE_DIRECT,
                request.getProxyNodeId());
        cluster.setStatus(cluster.getStatus() == null ? 1 : cluster.getStatus());
        cluster.setCreateTime(LocalDateTime.now());
        cluster.setUpdateTime(LocalDateTime.now());
        clusterMapper.insert(cluster);
        return toDto(cluster);
    }

    @RequiresPermission({"cluster:view", "cluster:manage", "deploy:create", "env:manage"})
    @GetMapping("/list")
    public List<ClusterDTO> listClusters() {
        return clusterMapper.selectList(new QueryWrapper<Cluster>().orderByAsc("name"))
            .stream()
            .map(this::toDto)
            .collect(Collectors.toList());
    }

    @RequiresPermission({"cluster:view", "cluster:manage"})
    @GetMapping("/{id}")
    public ClusterDTO getCluster(@PathVariable Long id) {
        Cluster cluster = clusterMapper.selectById(id);
        if (cluster == null) {
            throw new NotFoundException("集群不存在");
        }
        return toDto(cluster);
    }

    @RequiresPermission("cluster:manage")
    @PutMapping("/{id}")
    public ClusterDTO updateCluster(@PathVariable Long id, @RequestBody ClusterDTO request) {
        Cluster cluster = clusterMapper.selectById(id);
        if (cluster == null) {
            throw new NotFoundException("集群不存在");
        }

        // 名称没带表示不改，带了空值拒绝
        String name = RequiredFields.optionalText(request.getName(), "集群名称");
        BeanUtils.copyProperties(request, cluster, "id", "createTime", "credentialId", "name",
                "connectMode", "proxyNodeId");
        if (name != null) {
            cluster.setName(name);
        }
        applyCredential(cluster, request.getCredentialId());
        // 没带 connectMode 表示连接方式和代理节点都不改；带了 null 表示改回未设置
        if (request.connectModeProvided()) {
            applyConnectMode(cluster, request.getConnectMode(), request.getProxyNodeId());
        }
        cluster.setUpdateTime(LocalDateTime.now());
        clusterMapper.updateById(cluster);

        return toDto(cluster);
    }

    private void assertClusterName(String name, Long excludeId) {
        if (name == null || name.trim().isEmpty()) {
            throw new com.opsflow.common.exception.BusinessException("集群名称不能为空");
        }
        QueryWrapper<Cluster> wrapper = new QueryWrapper<Cluster>().eq("name", name.trim());
        if (excludeId != null) {
            wrapper.ne("id", excludeId);
        }
        if (clusterMapper.selectCount(wrapper) > 0) {
            throw new com.opsflow.common.exception.BusinessException("集群名称已存在");
        }
    }

    @RequiresPermission("cluster:manage")
    @DeleteMapping("/{id}")
    public boolean deleteCluster(@PathVariable Long id) {
        Long count = envMapper.selectCount(new QueryWrapper<Env>().eq("cluster_id", id));
        if (count != null && count > 0) {
            throw new com.opsflow.common.exception.BusinessException("该集群已被 " + count + " 个环境引用，无法删除");
        }
        return clusterMapper.deleteById(id) > 0;
    }

    /**
     * 集群连通性检测。可指定代理节点，不传则本机执行。
     */
    @RequiresPermission("cluster:manage")
    @PostMapping("/{id}/test")
    public ClusterCheckResultDTO testCluster(@PathVariable Long id,
                                               @RequestBody(required = false) ClusterCheckRequest request) {
        Long nodeId = request != null ? request.getNodeId() : null;
        return clusterConnectivityService.check(id, nodeId);
    }

    /** 只有「通过代理节点」才保存代理节点，其他方式一律清空 */
    private void applyConnectMode(Cluster cluster, String connectMode, Long proxyNodeId) {
        boolean proxy = DeployTarget.MODE_PROXY.equals(connectMode);
        if (connectMode != null && !proxy && !DeployTarget.MODE_DIRECT.equals(connectMode)) {
            throw new BusinessException("连接方式只能是 direct（直连）或 proxy（通过代理节点）");
        }
        if (proxy) {
            if (proxyNodeId == null) {
                throw new BusinessException("连接方式为「通过代理节点」时必须选择代理节点");
            }
            BuildNode node = buildNodeMapper.selectById(proxyNodeId);
            if (node == null) {
                throw new BusinessException("代理节点不存在");
            }
            if (!"deploy".equals(node.getNodeType())) {
                throw new BusinessException("代理节点只能选部署节点");
            }
        }
        cluster.setConnectMode(connectMode);
        cluster.setProxyNodeId(proxy ? proxyNodeId : null);
    }

    private void applyCredential(Cluster cluster, Long credentialId) {
        cluster.setCredentialId(credentialId);
        if (credentialId == null) {
            return;
        }
        Credential credential = credentialMapper.selectById(credentialId);
        if (credential == null) {
            throw new IllegalArgumentException("关联的凭据不存在");
        }
        if (credential.getStatus() != null && credential.getStatus() != 1) {
            throw new IllegalArgumentException("关联的凭据已禁用");
        }
        if (!"kubeconfig".equals(credential.getCredentialType())) {
            throw new IllegalArgumentException("集群只能关联类型为「K8s 集群」的凭据");
        }
    }

    private ClusterDTO toDto(Cluster cluster) {
        ClusterDTO dto = new ClusterDTO();
        BeanUtils.copyProperties(cluster, dto);
        if (cluster.getCredentialId() != null) {
            Credential credential = credentialMapper.selectById(cluster.getCredentialId());
            if (credential != null) {
                dto.setCredentialName(credential.getName());
            }
        }
        if (cluster.getProxyNodeId() != null) {
            BuildNode node = buildNodeMapper.selectById(cluster.getProxyNodeId());
            dto.setProxyNodeName(node != null ? node.getName() : null);
        }
        return dto;
    }
}
