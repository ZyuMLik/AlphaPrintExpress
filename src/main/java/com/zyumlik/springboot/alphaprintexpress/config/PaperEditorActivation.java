package com.zyumlik.springboot.alphaprintexpress.config;

import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "ape.papers", name = "write-mode", havingValue = "protected")
@Import(PaperWritePolicy.class)
public class PaperEditorActivation {
    @Bean
    SmartInitializingSingleton paperEditorSchemaGate(JdbcTemplate jdbc, PaperWritePolicy policy) {
        policy.requireProtectedEdit();
        return () -> {
            jdbc.execute("SELECT version FROM papers WHERE 1 = 0");
            jdbc.execute("""
                    SELECT actor_id, operation_key, operation_kind, request_format, request_hash,
                           paper_id, journal_id, response_status, response_type, response_body, created_at, completed_at
                    FROM paper_write_requests WHERE 1 = 0
                    """);
        };
    }
}
