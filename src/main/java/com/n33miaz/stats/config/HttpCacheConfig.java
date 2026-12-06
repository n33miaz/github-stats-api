package com.n33miaz.stats.config;

import com.n33miaz.stats.limit.UsageLimitProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.filter.ShallowEtagHeaderFilter;

@Configuration
@EnableConfigurationProperties({ CardCacheProperties.class, UsageLimitProperties.class })
public class HttpCacheConfig {

    /** Adds a strong ETag hashed from the response body and answers 304 on a matching If-None-Match. */
    @Bean
    public ShallowEtagHeaderFilter shallowEtagHeaderFilter() {
        ShallowEtagHeaderFilter filter = new ShallowEtagHeaderFilter();
        filter.setWriteWeakETag(false);
        return filter;
    }
}
