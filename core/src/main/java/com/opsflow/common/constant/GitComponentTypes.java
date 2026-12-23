package com.opsflow.common.constant;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 可以给服务当代码源的组件类型（component.type）。服务关联、取分支、拉代码凭据都按这里判断，不再各写一份。
 */
public final class GitComponentTypes {

    public static final String GITLAB = "gitlab";
    public static final String GITHUB = "github";
    /**
     * 通用 Git：Gitee、GitCode、Gitea 等任何支持 git 协议的服务。不调平台 API，
     * 取分支用 git ls-remote，拉代码凭据的用户名取自组件凭据。
     */
    public static final String GENERIC = "git";

    public static final List<String> ALL = Collections.unmodifiableList(Arrays.asList(GITLAB, GITHUB, GENERIC));

    private GitComponentTypes() {
    }

    /** 小写、去掉首尾空白；null 返回空串 */
    public static String normalize(String type) {
        return type == null ? "" : type.trim().toLowerCase(Locale.ROOT);
    }

    public static boolean isGitType(String type) {
        return ALL.contains(normalize(type));
    }

    public static boolean isGeneric(String type) {
        return GENERIC.equals(normalize(type));
    }
}
