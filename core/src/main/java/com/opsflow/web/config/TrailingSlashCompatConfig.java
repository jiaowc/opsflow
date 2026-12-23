package com.opsflow.web.config;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.filter.UrlHandlerFilter;

/**
 * 接口地址结尾多一个斜杠（如 {@code /api/pipelines/}）时按去掉斜杠的地址处理。
 * <p>
 * Spring Boot 2.7（Spring 5）默认让 {@code /api/xxx/} 也匹配 {@code /api/xxx}，拦截器的放行名单同样如此；
 * Spring 6 起默认不再这样匹配，Spring 7 删除了这个开关。这里用 Spring 自带的 {@link UrlHandlerFilter}
 * 在最前面把 {@code /api/**} 结尾的斜杠去掉（只改请求对象里的路径，不重定向），
 * 后面的审计、来源校验、登录拦截和接口匹配看到的都是去掉斜杠后的地址。页面和静态资源不受影响。
 * </p>
 */
@Configuration
public class TrailingSlashCompatConfig {

    @Bean
    public FilterRegistrationBean<UrlHandlerFilter> trailingSlashCompatFilter() {
        UrlHandlerFilter filter = UrlHandlerFilter.trailingSlashHandler("/api/**").wrapRequest().build();
        FilterRegistrationBean<UrlHandlerFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setName("trailingSlashCompatFilter");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }
}
