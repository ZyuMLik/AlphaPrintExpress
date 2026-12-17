package com.zyumlik.springboot.alphaprintexpress;

import com.zyumlik.springboot.alphaprintexpress.config.PaperEditorActivation;
import com.zyumlik.springboot.alphaprintexpress.config.SecurityConfig;
import com.zyumlik.springboot.alphaprintexpress.controller.PaperController;
import com.zyumlik.springboot.alphaprintexpress.controller.PaperWriteErrorHandler;
import com.zyumlik.springboot.alphaprintexpress.controller.REST.PaperDeleteController;
import com.zyumlik.springboot.alphaprintexpress.controller.REST.PaperEditorController;
import com.zyumlik.springboot.alphaprintexpress.controller.REST.PaperRestController;
import com.zyumlik.springboot.alphaprintexpress.controller.REST.SessionContextController;
import com.zyumlik.springboot.alphaprintexpress.model.MyUser;
import com.zyumlik.springboot.alphaprintexpress.model.Office;
import com.zyumlik.springboot.alphaprintexpress.model.Paper;
import com.zyumlik.springboot.alphaprintexpress.model.PaperLogs;
import com.zyumlik.springboot.alphaprintexpress.repository.OfficeRepository;
import com.zyumlik.springboot.alphaprintexpress.repository.PaperLogsRepository;
import com.zyumlik.springboot.alphaprintexpress.repository.PaperOperationRepository;
import com.zyumlik.springboot.alphaprintexpress.repository.PaperRepository;
import com.zyumlik.springboot.alphaprintexpress.repository.UserRepository;
import com.zyumlik.springboot.alphaprintexpress.service.OfficeServiceImpl;
import com.zyumlik.springboot.alphaprintexpress.service.PaperDeleteService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperEditorService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperLogsServiceImpl;
import com.zyumlik.springboot.alphaprintexpress.service.PaperServiceImpl;
import com.zyumlik.springboot.alphaprintexpress.service.PaperWriteService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionListener;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.servlet.ServletListenerRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/** Real catalogue controllers and security, with the same loopback-only fixture as the editor lab. */
@TestConfiguration(proxyBeanMethods = false)
@EnableAutoConfiguration
@EnableJpaRepositories(basePackageClasses = PaperRepository.class,
        includeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE,
                classes = {PaperRepository.class, OfficeRepository.class, PaperLogsRepository.class, UserRepository.class}))
@Import({SecurityConfig.class, PaperController.class, PaperRestController.class, PaperEditorController.class,
        PaperEditorActivation.class, PaperWriteErrorHandler.class, PaperWriteService.class, PaperEditorService.class,
        PaperServiceImpl.class, OfficeServiceImpl.class, PaperLogsServiceImpl.class, PaperOperationRepository.class,
        PapersV2EditorLab.SyntheticData.class, PapersMvcLab.LabMarker.class, ShaktiFactsLab.class,
        SessionContextController.class, PapersLabCalculator.class, PaperDeleteController.class, PaperDeleteService.class})
class PapersMvcLab {
    @Bean
    ServletListenerRegistrationBean<HttpSessionListener> labSessionTimeout() {
        int seconds = Integer.parseInt(System.getenv().getOrDefault("PAPERS_EDITOR_LAB_SESSION_SECONDS", "0"));
        if (seconds < 0 || seconds > 120) throw new IllegalArgumentException("Invalid lab session timeout");
        return new ServletListenerRegistrationBean<>(new HttpSessionListener() {
            @Override
            public void sessionCreated(HttpSessionEvent event) {
                if (seconds > 0) event.getSession().setMaxInactiveInterval(seconds);
            }
        });
    }

    @Bean
    PersistenceManagedTypes paperEntities() {
        return PersistenceManagedTypes.of(Paper.class.getName(), Office.class.getName(),
                PaperLogs.class.getName(), MyUser.class.getName());
    }

    @Bean
    ApplicationRunner seedLabAccount(JdbcTemplate jdbc, PasswordEncoder encoder) {
        return args -> {
            String password = encoder.encode(System.getenv("PAPERS_EDITOR_LAB_PASSWORD"));
            jdbc.update("INSERT INTO users (id, name, password, roles, account_instance_uuid) VALUES (?, ?, ?, ?, UNHEX(?))",
                    7, "paper-lab", password, "ROLE_ADMIN", "00000000000040008000000000000007");
            jdbc.update("INSERT INTO users (id, name, password, roles, account_instance_uuid) VALUES (?, ?, ?, ?, UNHEX(?))",
                    8, "paper-lab-super", password, "ROLE_SUPER_ADMIN", "00000000000040008000000000000008");
            jdbc.update("INSERT INTO users (id, name, password, roles, account_instance_uuid) VALUES (?, ?, ?, ?, UNHEX(?))",
                    9, "paper-lab-other", password, "ROLE_ADMIN", "00000000000040008000000000000009");
        };
    }

    @ControllerAdvice(assignableTypes = PaperController.class)
    static class LabMarker {
        @ModelAttribute
        void markResponse(HttpServletResponse response) {
            response.setHeader("X-APE-Papers-Editor-Lab", "synthetic");
        }
    }
}
