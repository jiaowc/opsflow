package com.opsflow.dao.mapper;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 流水线列表按关键字搜索：关键字要在分组之后判断（HAVING），「最新构建」和锚点才按整组取；
 * 放在 WHERE 里会先过滤行，MAX/MIN(id) 只在匹配的构建里取。
 * <p>这是生成 SQL 的结构检查，语义在真实 MySQL 上另行验证。</p>
 */
class BuildJobMapperKeywordSqlTest {

    private static final String NS = "com.opsflow.dao.mapper.BuildJobMapper.";
    private static Configuration configuration;

    @BeforeAll
    static void loadMapperXml() throws Exception {
        configuration = new Configuration();
        String resource = "mapper/BuildJobMapper.xml";
        try (InputStream in = BuildJobMapperKeywordSqlTest.class.getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(in, resource);
            new XMLMapperBuilder(in, configuration, resource, configuration.getSqlFragments()).parse();
        }
    }

    private static String sql(String id) {
        Map<String, Object> params = new HashMap<>();
        params.put("envId", 10L);
        params.put("envIds", null);
        params.put("serviceIds", null);
        params.put("keyword", "release-1");
        params.put("offset", 0);
        params.put("limit", 10);
        MappedStatement ms = configuration.getMappedStatement(NS + id);
        return ms.getBoundSql(params).getSql().replaceAll("\\s+", " ");
    }

    private static void assertKeywordFilteredAfterGrouping(String id) {
        String sql = sql(id);
        int groupBy = sql.indexOf("GROUP BY");
        int having = sql.indexOf("HAVING");
        assertTrue(groupBy > 0, sql);
        assertTrue(having > groupBy, "关键字要在 GROUP BY 之后用 HAVING 判断: " + sql);
        assertFalse(sql.substring(0, groupBy).contains("LIKE"), "WHERE 里不能按关键字过滤行: " + sql);
        assertTrue(sql.indexOf("env_id = ?") < groupBy, "环境过滤仍在 WHERE 里: " + sql);
    }

    @Test
    void pageQueryPicksLatestAndAnchorFromTheWholeGroup() {
        assertKeywordFilteredAfterGrouping("selectPipelineJobGroupPage");
    }

    @Test
    void countQueryUsesTheSameRule() {
        assertKeywordFilteredAfterGrouping("countPipelineJobGroups");
    }

    @Test
    void noKeywordMeansNoHaving() {
        Map<String, Object> params = new HashMap<>();
        params.put("envId", 10L);
        params.put("offset", 0);
        params.put("limit", 10);
        String sql = configuration.getMappedStatement(NS + "selectPipelineJobGroupPage")
                .getBoundSql(params).getSql();
        assertFalse(sql.contains("HAVING"), sql);
        assertFalse(sql.contains("LIKE"), sql);
    }
}
