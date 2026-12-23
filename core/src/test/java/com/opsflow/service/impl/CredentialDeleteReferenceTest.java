package com.opsflow.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.BuildNodeMapper;
import com.opsflow.dao.mapper.ClusterMapper;
import com.opsflow.dao.mapper.ComponentMapper;
import com.opsflow.dao.mapper.CredentialMapper;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 凭据被节点关联时不能删除（以前只检查组件和集群）。
 */
class CredentialDeleteReferenceTest {

    @Test
    void credentialUsedByNodeCannotBeDeleted() {
        CredentialServiceImpl service = MockInjector.inject(new CredentialServiceImpl());
        ComponentMapper componentMapper = MockInjector.field(service, "componentMapper");
        ClusterMapper clusterMapper = MockInjector.field(service, "clusterMapper");
        BuildNodeMapper buildNodeMapper = MockInjector.field(service, "buildNodeMapper");
        CredentialMapper credentialMapper = MockInjector.field(service, "credentialMapper");
        when(componentMapper.selectCount(any(Wrapper.class))).thenReturn(0L);
        when(clusterMapper.selectCount(any(Wrapper.class))).thenReturn(0L);
        when(buildNodeMapper.selectCount(any(Wrapper.class))).thenReturn(2L);

        BusinessException e = assertThrows(BusinessException.class, () -> service.delete(5L));

        assertTrue(e.getMessage().contains("2 个节点"), e.getMessage());
        verify(credentialMapper, never()).deleteById(anyLong());
    }
}
