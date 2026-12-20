package com.n33miaz.stats.config;

import com.n33miaz.stats.theme.ElementColors;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.QueryParameter;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.Contact;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

        /** Documents the element colour parameters, which the controller reads from the query. */
        @Bean
        public OpenApiCustomizer elementColorParameters() {
                return openApi -> ElementColors.all().forEach(element -> element.routes().forEach(route -> {
                        PathItem path = openApi.getPaths().get("/api/" + route);
                        if (path == null) {
                                return;
                        }
                        Operation get = path.getGet();
                        if (get.getParameters() == null || get.getParameters().stream()
                                        .noneMatch(p -> element.name().equals(p.getName()))) {
                                get.addParametersItem(new QueryParameter()
                                                .name(element.name())
                                                .description(element.description()
                                                                + (element.list() ? "" : " (hex without '#')"))
                                                .schema(new StringSchema()));
                        }
                }));
        }

        @Bean
        public OpenAPI customOpenAPI() {
                return new OpenAPI()
                                .info(new Info()
                                                .title("Github Stats API")
                                                .version("1.0.1")
                                                .description("API que gera métricas, cards e dashboards SVG dinâmicos para o README de perfis no GitHub.")
                                                .contact(new Contact()
                                                                .name("Neemias")
                                                                .url("https://github.com/n33miaz")));
        }
}