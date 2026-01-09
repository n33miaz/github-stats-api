package com.n33miaz.stats.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.Contact;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

        @Bean
        public OpenAPI customOpenAPI() {
                return new OpenAPI()
                                .info(new Info()
                                                .title("Github Stats API")
                                                .version("1.0.1")
                                                .description("API que gera métricas, cards e dashboards SVG dinâmicos para o README de perfis no GitHub.")
                                                .contact(new Contact()
                                                                .name("Neemias")
                                                                .url("https://github.com/n33miaz")
                                                                .email("ncormino@gmail.com")));
        }
}