package com.opsflow.dao.mapper;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 工作视图任务列表的顺序：按当前用户拖动排过的顺序；没排过的（含新建的）在最上面，按任务创建时间倒序。
 * 不再按「最近一次构建时间」排（否则一运行就跳到第一位）。分页和拖动排序用的是同一段排序 SQL。
 * <p>这是生成 SQL 的结构检查，语义在真实 MySQL 上另行验证。</p>
 */
class BuildJobMapperTaskOrderSqlTest {

    private static final String NS = "com.opsflow.dao.mapper.BuildJobMapper.";
    private static final String ORDER =
            "ORDER BY (o.sort_order IS NULL) DESC, o.sort_order ASC, g.first_time DESC, g.min_id DESC";
    private static Configuration configuration;

    @BeforeAll
    static void loadMapperXml() throws Exception {
        configuration = new Configuration();
        String resource = "mapper/BuildJobMapper.xml";
        try (InputStream in = BuildJobMapperTaskOrderSqlTest.class.getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(in, resource);
            new XMLMapperBuilder(in, configuration, resource, configuration.getSqlFragments()).parse();
        }
    }

    private static BoundSql bound(String id) {
        Map<String, Object> params = new HashMap<>();
        params.put("envId", 10L);
        params.put("userId", 7L);
        params.put("offset", 0);
        params.put("limit", 10);
        return configuration.getMappedStatement(NS + id).getBoundSql(params);
    }

    private static String sql(String id) {
        return bound(id).getSql().replaceAll("\\s+", " ");
    }

    @Test
    void pageIsOrderedByUsersOwnOrderThenCreationTime() {
        String sql = sql("selectPipelineJobGroupPage");
        assertTrue(sql.contains("LEFT JOIN pipeline_task_order o ON o.user_id = ? AND o.anchor_job_id = g.min_id"), sql);
        assertTrue(sql.contains(ORDER), sql);
        assertTrue(sql.contains("MIN(bj.create_time) AS first_time"), sql);
        assertFalse(sql.contains("latest_time"), "不能再按最近一次构建时间排序: " + sql);
        assertTrue(sql.indexOf("LIMIT") > sql.indexOf(ORDER), sql);
    }

    @Test
    void userIdIsBoundAsParameter() {
        BoundSql bound = bound("selectPipelineJobGroupPage");
        boolean hasUserId = bound.getParameterMappings().stream().anyMatch(m -> "userId".equals(m.getProperty()));
        assertTrue(hasUserId, bound.getSql());
    }

    @Test
    void reorderUsesTheSameOrderWithoutPaging() {
        String page = sql("selectPipelineJobGroupPage");
        String all = sql("selectPipelineTaskAnchorsOrdered");
        assertTrue(all.startsWith("SELECT g.min_id FROM"), all);
        assertFalse(all.contains("LIMIT"), all);
        String pageFrom = page.substring(page.indexOf(" FROM "), page.indexOf(" LIMIT"));
        assertEquals(pageFrom, all.substring(all.indexOf(" FROM ")));
    }
}
