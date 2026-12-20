package com.n33miaz.stats.config;

import com.n33miaz.stats.limit.UsageLimitProperties;
import com.n33miaz.stats.style.CardStyleFilter;
import org.springframework.core.Ordered;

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
        ShallowEtagHeaderFilter filter = new OrderedEtagFilter();
        filter.setWriteWeakETag(false);
        return filter;
    }

    /** Runs just outside the card style filter, so the ETag hashes the final body. */
    static final class OrderedEtagFilter extends ShallowEtagHeaderFilter implements Ordered {
        @Override
        public int getOrder() {
            return CardStyleFilter.ORDER - 1;
        }
    }
}
