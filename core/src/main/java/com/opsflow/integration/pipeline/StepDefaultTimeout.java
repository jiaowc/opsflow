package com.opsflow.integration.pipeline;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 流水线步骤没填超时时用的默认超时（秒），配置项 {@code opsflow.pipeline.step-default-timeout-seconds}，默认 3600。
 * <p>用在三处：新建 / 修改步骤定义没带超时时保存的值、步骤定义没有超时时解析出的值、执行时步骤仍没有超时时的兜底。
 * 已填了超时的步骤（步骤定义或流水线里覆盖的）一律按填的值，不受这个配置影响。</p>
 */
@Slf4j
@Component
public class StepDefaultTimeout {

    /**
     * 默认 1 小时：与 GitLab CI 作业的默认超时一致；第一次 Maven / npm 构建要下载依赖，常常要十几分钟，
     * 太短会让首次构建必然失败。超时只用来收掉卡死的步骤，填了超时的步骤不受影响。
     */
    public static final int DEFAULT_SECONDS = 3600;

    private final int seconds;

    public StepDefaultTimeout(@Value("${opsflow.pipeline.step-default-timeout-seconds:" + DEFAULT_SECONDS + "}") int seconds) {
        if (seconds < 1) {
            log.warn("opsflow.pipeline.step-default-timeout-seconds={} 无效（不能小于 1），改用默认 {} 秒", seconds, DEFAULT_SECONDS);
            this.seconds = DEFAULT_SECONDS;
        } else {
            this.seconds = seconds;
        }
    }

    public int seconds() {
        return seconds;
    }

    /** 填了（≥ 1）就用填的，否则用默认超时 */
    public int orDefault(Integer timeoutSeconds) {
        return timeoutSeconds != null && timeoutSeconds >= 1 ? timeoutSeconds : seconds;
    }

    /** 同 {@link #orDefault(Integer)}；没有注入组件（如直接 new 的对象）时用 {@link #DEFAULT_SECONDS} */
    public static int orDefault(StepDefaultTimeout policy, Integer timeoutSeconds) {
        if (policy != null) {
            return policy.orDefault(timeoutSeconds);
        }
        return timeoutSeconds != null && timeoutSeconds >= 1 ? timeoutSeconds : DEFAULT_SECONDS;
    }
}
