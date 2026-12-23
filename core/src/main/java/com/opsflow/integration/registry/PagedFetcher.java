package com.opsflow.integration.registry;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 镜像仓库列表接口的翻页（Registry v2 的 tags/list、Harbor 的项目 / 仓库 / 制品列表都按 {@code Link: <…>; rel="next"} 给下一页）。
 * <p>有两道上限，防止仓库极大时请求过多、页面一直转圈：最多翻 {@code maxPages} 页，总耗时超过 {@code timeoutMs} 就不再取下一页
 * （不打断正在进行的请求，单个请求另有读超时）。到了上限、或者后面某一页失败时，返回已经取到的部分，
 * 用 {@link PartialList} 标明没取全，并打一条 WARN。</p>
 * <p>第一页就失败时：404 当成空列表（仓库或项目不存在），其他状态码和网络错误抛 {@link RegistryException}，
 * 由调用方报给用户，而不是显示成「没有数据」。</p>
 */
public final class PagedFetcher {

    private static final Logger log = LoggerFactory.getLogger(PagedFetcher.class);
    private static final Pattern LINK_NEXT = Pattern.compile("<([^>]+)>\\s*;\\s*rel=\"?next\"?");

    /** 一页的解析，可以抛任何异常（JSON 格式不对等），按这一页请求失败处理 */
    public interface PageParser<T> {
        List<T> parse(RegistryHttpClient.Response response) throws Exception;
    }

    private PagedFetcher() {
    }

    /**
     * 从 firstUrl 开始按 Link 头翻页，把每页解析出的条目依次拼起来。
     *
     * @param what   日志和报错里说明查的是什么，如「镜像标签 team/app」
     * @param get    发一次请求（已处理好认证）
     * @param enough 已经够用时返回 true，就不再取下一页（不算没取全）；不需要时传 null
     */
    public static <T> List<T> fetchAll(String what, String firstUrl, String baseUrl,
                                Function<String, RegistryHttpClient.Response> get, PageParser<T> parser,
                                int maxPages, long timeoutMs, Predicate<List<T>> enough) {
        return fetchAll(what, firstUrl, baseUrl, get, parser, maxPages, timeoutMs, enough, System::currentTimeMillis);
    }

    public static <T> List<T> fetchAll(String what, String firstUrl, String baseUrl,
                                Function<String, RegistryHttpClient.Response> get, PageParser<T> parser,
                                int maxPages, long timeoutMs, Predicate<List<T>> enough, LongSupplier clock) {
        long deadline = clock.getAsLong() + timeoutMs;
        List<T> items = new ArrayList<>();
        String url = firstUrl;
        int page = 0;
        while (url != null) {
            if (page >= maxPages) {
                return partial(what, items, PartialList.REASON_PAGES, page);
            }
            if (page > 0 && clock.getAsLong() > deadline) {
                return partial(what, items, PartialList.REASON_TIMEOUT, page);
            }
            RegistryHttpClient.Response response;
            List<T> parsed;
            try {
                response = get.apply(url);
                if (!response.isSuccess() || response.getBody() == null) {
                    if (page == 0 && response.getStatus() == 404) {
                        return items;
                    }
                    throw new RegistryException("获取" + what + "失败（HTTP " + response.getStatus() + "）");
                }
                parsed = parser.parse(response);
            } catch (Exception e) {
                if (page == 0) {
                    throw e instanceof RegistryException ? (RegistryException) e
                            : new RegistryException("获取" + what + "失败: " + e.getMessage(), e);
                }
                log.warn("获取{}的第 {} 页失败: {}", what, page + 1, e.getMessage());
                return partial(what, items, PartialList.REASON_ERROR, page);
            }
            if (parsed != null) {
                items.addAll(parsed);
            }
            page++;
            if (enough != null && enough.test(items)) {
                return items;
            }
            url = nextPage(baseUrl, response);
        }
        return items;
    }

    private static <T> List<T> partial(String what, List<T> items, String reason, int pages) {
        log.warn("{}没有取全：已取 {} 页 {} 条，原因 {}（可调大 opsflow.registry.list-max-pages / list-timeout-ms）",
                what, pages, items.size(), reason);
        return PartialList.truncated(items, reason);
    }

    /** 响应头 Link 里 rel="next" 的地址；相对地址拼上 baseUrl；没有下一页返回 null */
    public static String nextPage(String baseUrl, RegistryHttpClient.Response response) {
        Optional<String> link = response.header("Link");
        if (!link.isPresent()) {
            return null;
        }
        Matcher matcher = LINK_NEXT.matcher(link.get());
        if (!matcher.find()) {
            return null;
        }
        String next = matcher.group(1);
        return next.startsWith("http") ? next : baseUrl + next;
    }
}
