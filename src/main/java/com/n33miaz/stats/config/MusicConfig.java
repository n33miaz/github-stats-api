package com.n33miaz.stats.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(ListenBrainzProperties.class)
public class MusicConfig {
}
