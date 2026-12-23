package com.opsflow.service.impl.pipeline;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.common.exception.NotFoundException;
import com.opsflow.dao.mapper.BuildJobMapper;
import com.opsflow.dao.mapper.PipelineTaskOrderMapper;
import com.opsflow.dao.model.PipelineTaskOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * 工作视图流水线任务的手动排序（每人一份）。
 * <p>拖动时把当前用户能看到的全部任务按「拖动后的顺序」整份写入，之后新建的任务没有记录，排在最上面。
 * 顺序是全局一份：各视图按环境过滤后，相对顺序一致。</p>
 */
@Component
public class PipelineTaskOrderService {

    @Autowired
    private BuildJobMapper buildJobMapper;

    @Autowired
    private PipelineTaskOrderMapper taskOrderMapper;

    @Autowired
    private PipelineJobQueryService queryService;

    @Autowired
    private PipelineJobSupport support;

    /**
     * 把任务 source 移到 target 的位置（与工作视图标签页拖动一致：往下拖放在 target 之后，往上拖放在 target 之前）。
     *
     * @param sourceId 被拖动的任务（锚点构建 ID）
     * @param targetId 放下位置的任务（锚点构建 ID）
     */
    @Transactional
    public void move(Long sourceId, Long targetId) {
        if (sourceId == null || targetId == null) {
            throw new BusinessException("请指定要移动的任务和目标位置");
        }
        Long userId = support.getCurrentUserId();
        if (userId == null) {
            throw new BusinessException("请先登录");
        }
        List<Long> ordered = visibleTasksInOrder(userId);
        int from = ordered.indexOf(sourceId);
        int to = ordered.indexOf(targetId);
        if (from < 0 || to < 0) {
            throw new NotFoundException("流水线任务不存在或无权查看，请刷新列表后再试");
        }
        if (from == to) {
            return;
        }
        List<Long> next = new ArrayList<>(ordered);
        next.remove(from);
        next.add(to, sourceId);
        saveOrder(userId, next);
    }

    /** 删除任务时清掉各人对它的排序 */
    public void forgetTasks(Collection<Long> anchorJobIds) {
        if (anchorJobIds == null || anchorJobIds.isEmpty()) {
            return;
        }
        taskOrderMapper.delete(new LambdaQueryWrapper<PipelineTaskOrder>()
                .in(PipelineTaskOrder::getAnchorJobId, anchorJobIds));
    }

    private List<Long> visibleTasksInOrder(Long userId) {
        PipelineJobQueryService.ListScope scope = queryService.resolveListScope(null, null);
        if (scope == null) {
            return Collections.emptyList();
        }
        List<Long> anchors = buildJobMapper.selectPipelineTaskAnchorsOrdered(
                scope.envId, scope.envIds, scope.serviceIds, null, userId);
        return anchors != null ? anchors : Collections.emptyList();
    }

    private void saveOrder(Long userId, List<Long> anchors) {
        taskOrderMapper.delete(new LambdaQueryWrapper<PipelineTaskOrder>().eq(PipelineTaskOrder::getUserId, userId));
        int sort = 1;
        for (Long anchor : anchors) {
            PipelineTaskOrder row = new PipelineTaskOrder();
            row.setUserId(userId);
            row.setAnchorJobId(anchor);
            row.setSortOrder(sort++);
            taskOrderMapper.insert(row);
        }
    }
}
