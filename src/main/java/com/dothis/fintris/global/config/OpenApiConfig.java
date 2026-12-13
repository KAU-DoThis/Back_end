package com.dothis.fintris.global.config;

import io.swagger.v3.core.jackson.ModelResolver;
import io.swagger.v3.core.jackson.TypeNameResolver;
import io.swagger.v3.core.util.Json31;
import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

// Swagger 오른쪽 위 Authorize 버튼. 로그인 응답의 accessToken을 넣으면 Try it out 요청에 Authorization: Bearer 헤더가 붙는다
// 기본은 모든 API에 토큰을 붙이고, 로그인 없이 쓰는 API(가입·로그인·약관 목록)는 컨트롤러에서 빈 @SecurityRequirements로 뺀다
@Configuration
@OpenAPIDefinition(
        info = @Info(title = "FINTRIS API", version = "v1",
                description = "응답은 { isSuccess, code, message, result } 형식. 로그인 후 Authorize에 accessToken을 넣는다"),
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
@SecurityScheme(name = OpenApiConfig.BEARER, type = SecuritySchemeType.HTTP, scheme = "bearer", bearerFormat = "JWT")
public class OpenApiConfig {

    public static final String BEARER = "bearerAuth";

    // 기본 이름은 클래스 단순 이름이라, 여러 DTO의 안쪽 record(Item·Result 등)가 한 스키마로 합쳐져 다른 DTO 모양이 보였다
    // 안쪽 타입은 바깥 클래스 이름을 앞에 붙인다 (BlockProposalConfirmRequest.Item → BlockProposalConfirmRequestItem)
    // springdoc이 같은 종류의 기본 ModelResolver를 빼고 이 빈으로 바꿔 끼운다
    @Bean
    public ModelResolver nestedNameModelResolver() {
        return new ModelResolver(Json31.mapper(), new NestedTypeNameResolver()).openapi31(true);
    }

    static class NestedTypeNameResolver extends TypeNameResolver {

        @Override
        protected String getNameOfClass(Class<?> cls) {
            Class<?> outer = cls.getEnclosingClass();
            return outer == null ? super.getNameOfClass(cls) : getNameOfClass(outer) + cls.getSimpleName();
        }
    }
}
