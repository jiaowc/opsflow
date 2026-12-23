package com.opsflow.support;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;

/**
 * 纯单元测试里初始化实体的 TableInfo / lambda 缓存。
 * <p>
 * 被测代码用了 {@code LambdaQueryWrapper} / {@code LambdaUpdateWrapper} 时，MyBatis-Plus 要先有实体的 lambda 缓存，
 * 否则报「can not find lambda cache for this entity」。线上由 Spring 启动时初始化；单元测试不启动容器，
 * 要在 {@code @BeforeAll} 里调本方法，不能指望别的测试类先跑过（单独跑或换了执行顺序就会失败）。
 * </p>
 */
public final class MybatisTableInfo {

    private MybatisTableInfo() {
    }

    /** 已初始化过的实体跳过，可重复调用 */
    public static void init(Class<?>... entities) {
        for (Class<?> entity : entities) {
            if (TableInfoHelper.getTableInfo(entity) == null) {
                TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), entity);
            }
        }
    }
}
