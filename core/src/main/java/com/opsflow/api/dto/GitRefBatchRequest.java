package com.opsflow.api.dto;

import lombok.Data;

import java.util.List;

@Data
public class GitRefBatchRequest {

    private List<GitRefQuery> queries;

    @Data
    public static class GitRefQuery {
        /** 必填：按服务查询，仓库地址和 Git 组件取自服务 */
        private Long serviceId;
        /** 已不再使用：只传仓库地址的旧格式会被拒绝，保留字段只为让旧请求能解析并给出明确提示 */
        private String gitRepo;
        private String type;
    }
}
