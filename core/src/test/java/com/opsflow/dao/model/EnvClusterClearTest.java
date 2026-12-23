package com.opsflow.dao.model;

import com.baomidou.mybatisplus.core.metadata.TableFieldInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.opsflow.support.MybatisTableInfo;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 编辑环境时清空集群要真的写进库：updateById 默认跳过值为 null 的字段，cluster_id 必须无条件出现在 SET 里。
 */
class EnvClusterClearTest {

    @BeforeAll
    static void initTableInfo() {
        MybatisTableInfo.init(Env.class);
    }

    @Test
    void updateByIdWritesClusterIdEvenWhenItIsNull() {
        String set = sqlSetOf("clusterId");

        assertTrue(set.contains("cluster_id=#{et.clusterId}"), set);
        // 默认策略生成 <if test="et['clusterId'] != null">，值为 null 时整列被跳过
        assertFalse(set.contains("<if "), "clusterId 为 null 时不能被跳过：" + set);
    }

    @Test
    void otherNullableColumnsStillKeepTheirValueWhenNull() {
        // 只放开 cluster_id：namespace 等列维持「为 null 时不改」
        assertTrue(sqlSetOf("k8sNamespace").contains("<if "));
    }

    private static String sqlSetOf(String property) {
        TableInfo info = TableInfoHelper.getTableInfo(Env.class);
        TableFieldInfo field = info.getFieldList().stream()
                .filter(f -> property.equals(f.getProperty())).findFirst().orElse(null);
        assertNotNull(field, property);
        // ignoreIf=false：按字段的更新策略生成，与 updateById 实际用的 SET 片段一致
        return field.getSqlSet(false, "et.");
    }
}
