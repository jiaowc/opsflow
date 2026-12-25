package com.opsflow.service.reference;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.ClusterMapper;
import com.opsflow.dao.model.Cluster;
import com.opsflow.spi.ResourceReferenceChecker;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.stream.Collectors;

/** 被集群用作代理节点的节点不能删除 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ClusterProxyNodeReferenceChecker implements ResourceReferenceChecker {

    private final ClusterMapper clusterMapper;

    public ClusterProxyNodeReferenceChecker(ClusterMapper clusterMapper) {
        this.clusterMapper = clusterMapper;
    }

    @Override
    public void assertDeletable(String resourceType, Long resourceId) {
        if (!NODE.equals(resourceType)) {
            return;
        }
        List<Cluster> clusters = clusterMapper.selectList(new QueryWrapper<Cluster>()
                .select("id", "name").eq("proxy_node_id", resourceId).orderByAsc("id"));
        if (clusters != null && !clusters.isEmpty()) {
            List<String> names = clusters.stream().map(Cluster::getName).collect(Collectors.toList());
            throw new BusinessException("该节点仍被 " + clusters.size() + " 个集群用作代理节点："
                    + ReferenceMessages.joinNames(names) + "。请先在「集群管理」里改选其他节点或改为直连");
        }
    }
}
