
package com.malik.reservation.common.config;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.parameters.Parameter;
import org.springframework.context.annotation.Configuration;

import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.StringSchema;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;

import java.util.ArrayList;
import java.util.List;

@Configuration
@OpenAPIDefinition(
        info = @Info(
                title = "Concurrency-Safe Reservation Engine API",
                version = "v1",
                description = """
                        REST API for managing events, resources, and reservations.

                        Supports concurrency-safe resource reservation,
                        temporary holds, confirmation, cancellation,
                        scheduled expiry, and idempotent hold creation.
                        """
        )
)
@SecurityScheme(
        name = "Bearer Authentication",
        type = SecuritySchemeType.HTTP,
        scheme = "bearer",
        bearerFormat = "JWT"
)
public class OpenApiConfig {
        @Bean
        public OpenApiCustomizer reservationApiPageableCustomizer() {
                return openApi -> {
                        addPaginationParameters(
                                openApi,
                                "/api/v1/events",
                                "startTime,ASC"
                        );

                        addPaginationParameters(
                                openApi,
                                "/api/v1/admin/events",
                                "createdAt,DESC"
                        );
                };
        }

        private void addPaginationParameters(OpenAPI openApi, String path, String defaultSort) {
                var pathItem = openApi.getPaths().get(path);

                if (pathItem == null || pathItem.getGet() == null) {
                        return;
                }

                Operation operation = pathItem.getGet();

                if (operation.getParameters() == null) {
                        operation.setParameters(new ArrayList<>());
                }

                operation.getParameters().removeIf(parameter -> "pageable".equals(parameter.getName()));

                operation.addParametersItem(
                        new Parameter()
                                .name("page")
                                .in("query")
                                .description("Zero-based page index")
                                .schema(new IntegerSchema()
                                        .minimum(java.math.BigDecimal.ZERO)
                                        ._default(0))
                );

                operation.addParametersItem(
                        new Parameter()
                                .name("size")
                                .in("query")
                                .description("Number of records per page")
                                .schema(new IntegerSchema()
                                        .minimum(java.math.BigDecimal.ONE)
                                        ._default(10))
                );

                operation.addParametersItem(
                        new Parameter()
                                .name("sort")
                                .in("query")
                                .description("Sorting criteria in the format: property,direction")
                                .schema(new StringSchema()
                                        ._default(defaultSort))
                );
        }
}