package com.opsflow.service.reference;

import com.opsflow.spi.ResourceReferenceChecker;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 删除资源前的引用检查入口：按顺序调用所有 {@link ResourceReferenceChecker}，
 * 核心自带的实现排在前面（{@code @Order(HIGHEST_PRECEDENCE)}），企业版等扩展的实现在后。
 * 任何一个实现发现引用就抛 {@link com.opsflow.common.exception.BusinessException}，删除不会执行。
 */
@Component
public class ResourceDeletionGuard {

    private final List<ResourceReferenceChecker> checkers;

    @Autowired
    public ResourceDeletionGuard(ObjectProvider<ResourceReferenceChecker> checkers) {
        this(checkers.orderedStream().collect(Collectors.toList()));
    }

    /** 测试用：直接给定检查器（按列表顺序调用） */
    public ResourceDeletionGuard(List<ResourceReferenceChecker> checkers) {
        this.checkers = new ArrayList<>(checkers);
    }

    /**
     * @param resourceType {@link ResourceReferenceChecker} 里的类型常量
     * @param resourceId   资源 ID
     */
    public void assertDeletable(String resourceType, Long resourceId) {
        for (ResourceReferenceChecker checker : checkers) {
            checker.assertDeletable(resourceType, resourceId);
        }
    }
}
