package com.utp;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

class EndpointSecurityTests extends HttpTest {

    @Test
    void everyEndpointStatesWhoMayUseIt(@Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping mapping) {
        assertThat(mapping.getHandlerMethods().values())
                .filteredOn(method -> method.getBeanType().getPackageName().startsWith("com.utp"))
                .isNotEmpty()
                .allSatisfy(method -> assertThat(method.hasMethodAnnotation(PreAuthorize.class)).as("%s", method).isTrue());
    }
}
