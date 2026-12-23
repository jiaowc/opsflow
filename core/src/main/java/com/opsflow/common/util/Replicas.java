package com.opsflow.common.util;

import com.opsflow.common.exception.BusinessException;

/**
 * Deployment 副本数（模版变量 ${replicas}）的校验与取值。
 * <p>
 * 取值顺序：上线任务本次修改（企业版，由调用方先处理）→ 流水线任务 → 环境默认 → {@link #DEFAULT}。
 * 只有模版里写了 ${replicas} 才会用到这个值。
 * </p>
 */
public final class Replicas {

    /** 都没设置时的默认值，和内置 Deployment 模版原来写死的 replicas: 1 一致 */
    public static final int DEFAULT = 1;

    /**
     * 上限：防止手误填出很大的数一次拉起大量 Pod（多填一个 0 就是 10 倍）。
     * 确实需要更多副本的服务，模版里直接写死或用 HPA。
     */
    public static final int MAX = 100;

    /** 来源：流水线任务里设置的值 */
    public static final String SOURCE_TASK = "task";
    /** 来源：环境的默认副本数 */
    public static final String SOURCE_ENV = "env";
    /** 来源：都没设置，取 {@link #DEFAULT} */
    public static final String SOURCE_DEFAULT = "default";
    /** 来源：上线任务里本次修改的值（企业版） */
    public static final String SOURCE_DEPLOY_TASK = "deployTask";

    private Replicas() {
    }

    /**
     * 校验副本数：可以为空（表示不设置，跟随下一级）；不为空时必须在 0 ~ {@link #MAX} 之间。
     * 允许 0：K8s 本身支持缩到 0，用来临时停掉一个服务而不删除 Deployment。
     *
     * @param value 副本数，可为 null
     * @param label 报错时的字段名，如「默认副本数」
     * @return 原值
     */
    public static Integer validate(Integer value, String label) {
        if (value != null && (value < 0 || value > MAX)) {
            throw new BusinessException(label + "必须是 0 ~ " + MAX + " 之间的整数");
        }
        return value;
    }

    /**
     * 按「流水线任务 → 环境默认 → 1」取实际生效的副本数。
     * 已保存的值超出范围（例如直接改库）时跳过这一级，不让一次运行因此失败。
     *
     * @param taskReplicas 流水线任务设置的副本数，null 表示跟随环境
     * @param envDefault   环境的默认副本数，null 表示没设置
     * @return 实际值和来源
     */
    public static Resolved resolve(Integer taskReplicas, Integer envDefault) {
        if (inRange(taskReplicas)) {
            return new Resolved(taskReplicas, SOURCE_TASK);
        }
        if (inRange(envDefault)) {
            return new Resolved(envDefault, SOURCE_ENV);
        }
        return new Resolved(DEFAULT, SOURCE_DEFAULT);
    }

    /**
     * 把字符串（如旧版构建接口 buildParameters 里的 replicas）解析成副本数；不是 0 ~ {@link #MAX} 的整数时返回 null。
     */
    public static Integer parse(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        try {
            int value = Integer.parseInt(raw.trim());
            return inRange(value) ? value : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 流水线任务设置的副本数：优先 build_job.replicas；为空时兼容旧接口 buildParameters 里的 replicas
     * （1.x 的 POST /api/build/start 可以这样传）。都没有返回 null，表示跟随环境。
     */
    public static Integer taskValue(Integer column, String legacyParam) {
        return column != null ? column : parse(legacyParam);
    }

    /** 是否是 0 ~ {@link #MAX} 之间的值 */
    public static boolean inRange(Integer value) {
        return value != null && value >= 0 && value <= MAX;
    }

    /** 实际生效的副本数及来源（{@link #SOURCE_TASK} / {@link #SOURCE_ENV} / {@link #SOURCE_DEFAULT}） */
    public static final class Resolved {
        private final int value;
        private final String source;

        public Resolved(int value, String source) {
            this.value = value;
            this.source = source;
        }

        public int getValue() {
            return value;
        }

        public String getSource() {
            return source;
        }
    }
}
