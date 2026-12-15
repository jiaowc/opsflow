package com.opsflow.service.impl.pipeline;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.opsflow.common.constant.BuildStatus;
import com.opsflow.dao.mapper.BuildJobMapper;
import com.opsflow.dao.model.BuildJob;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 某服务在某环境上部署成功过的历史镜像（只读）。流水线回滚列候选版本、扩展（如企业版生成回滚上线任务）
 * 找「上一个版本」都用它，取数规则只有一份。
 * <p>来源不区分：手动流水线、扩展创建的 Job、以前的回滚记录都算；镜像先取 {@code image_full_name} 列，
 * 没有时取构建参数里的 {@code imageFullName} / {@code image}。</p>
 * <p>本类不做权限和生产部署策略判断，由调用方负责。</p>
 */
@Component
public class RollbackHistoryQuery {

    /** 一次最多看最近多少条成功记录 */
    static final int SCAN_LIMIT = 50;

    @Autowired
    private BuildJobMapper buildJobMapper;

    @Autowired
    private PipelineJobSupport support;

    /** 最近的成功记录（有镜像的），按创建时间倒序 */
    public List<BuildJob> listSuccessfulJobsWithImage(Long serviceId, Long envId) {
        return listSuccessfulJobsWithImage(serviceId, envId, null);
    }

    /**
     * 早于 {@code before}（创建时间严格小于）的成功记录（有镜像的），按创建时间倒序；{@code before} 为 null 时不限时间。
     */
    public List<BuildJob> listSuccessfulJobsWithImage(Long serviceId, Long envId, LocalDateTime before) {
        if (serviceId == null || envId == null) {
            return Collections.emptyList();
        }
        QueryWrapper<BuildJob> wrapper = new QueryWrapper<>();
        wrapper.eq("service_id", serviceId)
                .eq("env_id", envId)
                .eq("status", BuildStatus.SUCCESS)
                .and(w -> w.isNotNull("image_full_name").ne("image_full_name", "")
                        .or().isNotNull("build_parameters").ne("build_parameters", ""))
                .lt(before != null, "create_time", before)
                .orderByDesc("create_time")
                .last("LIMIT " + SCAN_LIMIT);
        List<BuildJob> jobs = buildJobMapper.selectList(wrapper);
        List<BuildJob> filtered = new ArrayList<>();
        if (jobs == null) {
            return filtered;
        }
        for (BuildJob job : jobs) {
            String image = imageOf(job);
            if (image != null && !image.isEmpty()) {
                filtered.add(job);
            }
        }
        return filtered;
    }

    /** Job 部署的镜像地址；没有时返回 null */
    public String imageOf(BuildJob job) {
        if (job == null) {
            return null;
        }
        Map<String, String> params = support.parseBuildParamMap(job.getBuildParameters());
        return support.firstNonEmpty(job.getImageFullName(), params.get("imageFullName"), params.get("image"));
    }

    /** Job 的镜像 tag：先取 image_tag 列，再取分支（CD Job 的分支就是 tag）、构建参数，最后从镜像地址截取 */
    public String tagOf(BuildJob job) {
        if (job == null) {
            return null;
        }
        Map<String, String> params = support.parseBuildParamMap(job.getBuildParameters());
        String tag = support.firstNonEmpty(job.getImageTag(), job.getBranch(), params.get("imageTag"));
        if (tag != null) {
            return tag;
        }
        String image = imageOf(job);
        if (image == null) {
            return null;
        }
        int colon = image.lastIndexOf(':');
        return colon > 0 ? image.substring(colon + 1) : image;
    }
}
