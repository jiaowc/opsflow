package com.opsflow.integration.registry;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** 列表翻页：Link 头、页数和耗时上限、第一页和后续页失败的处理 */
class PagedFetcherTest {

    private static final String BASE = "http://reg.local";

    /** 按地址返回预设响应，记下请求过的地址；每次请求让时钟走 step 毫秒 */
    private static final class Pages {
        final Map<String, RegistryHttpClient.Response> byUrl = new HashMap<>();
        final List<String> requested = new ArrayList<>();
        final AtomicLong now = new AtomicLong();
        long step;

        Pages page(String url, String items, String next) {
            Map<String, List<String>> headers = next == null ? Collections.emptyMap()
                    : Collections.singletonMap("Link", Collections.singletonList("<" + next + ">; rel=\"next\""));
            byUrl.put(url, new RegistryHttpClient.Response(200, items, headers));
            return this;
        }

        RegistryHttpClient.Response get(String url) {
            requested.add(url);
            now.addAndGet(step);
            return byUrl.getOrDefault(url, new RegistryHttpClient.Response(404, "", null));
        }

        List<String> fetch(int maxPages, long timeoutMs) {
            return PagedFetcher.fetchAll("测试列表", BASE + "/p0", BASE, this::get,
                    r -> Arrays.asList(r.getBody().split(",")), maxPages, timeoutMs, null, now::get);
        }
    }

    @Test
    void 相对和绝对的下一页地址都能跟上() {
        Pages pages = new Pages()
                .page(BASE + "/p0", "a", "/p1")
                .page(BASE + "/p1", "b", BASE + "/p2")
                .page(BASE + "/p2", "c", null);
        List<String> items = pages.fetch(10, 20000);
        assertEquals(Arrays.asList("a", "b", "c"), items);
        assertNull(PartialList.reasonOf(items));
    }

    @Test
    void 总耗时超过预算就不再取下一页() {
        Pages pages = new Pages()
                .page(BASE + "/p0", "a", "/p1")
                .page(BASE + "/p1", "b", "/p2")
                .page(BASE + "/p2", "c", null);
        pages.step = 15000;
        List<String> items = pages.fetch(10, 20000);
        assertEquals(Arrays.asList("a", "b"), items);
        assertEquals(PartialList.REASON_TIMEOUT, PartialList.reasonOf(items));
    }

    @Test
    void 到了页数上限但已经没有下一页时不算没取全() {
        Pages pages = new Pages().page(BASE + "/p0", "a", "/p1").page(BASE + "/p1", "b", null);
        List<String> items = pages.fetch(2, 20000);
        assertEquals(Arrays.asList("a", "b"), items);
        assertNull(PartialList.reasonOf(items));
    }

    @Test
    void 够用了就停_不算没取全() {
        Pages pages = new Pages().page(BASE + "/p0", "a,b", "/p1").page(BASE + "/p1", "c", null);
        List<String> items = PagedFetcher.fetchAll("测试列表", BASE + "/p0", BASE, pages::get,
                r -> Arrays.asList(r.getBody().split(",")), 10, 20000, got -> got.size() >= 2, pages.now::get);
        assertEquals(Arrays.asList("a", "b"), items);
        assertEquals(Collections.singletonList(BASE + "/p0"), pages.requested);
        assertNull(PartialList.reasonOf(items));
    }

    @Test
    void 第一页内容解析失败时报错() {
        Pages pages = new Pages().page(BASE + "/p0", "x", null);
        RegistryException e = assertThrows(RegistryException.class, () -> PagedFetcher.fetchAll("测试列表",
                BASE + "/p0", BASE, pages::get, r -> {
                    throw new IllegalStateException("不是 JSON");
                }, 10, 20000, null, pages.now::get));
        assertEquals("获取测试列表失败: 不是 JSON", e.getMessage());
    }
}
