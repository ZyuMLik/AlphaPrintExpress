package com.zyumlik.springboot.alphaprintexpress;

import com.zyumlik.springboot.alphaprintexpress.config.PaperEditorActivation;
import com.zyumlik.springboot.alphaprintexpress.config.PaperWritePolicy;
import com.zyumlik.springboot.alphaprintexpress.controller.REST.PaperEditorController;
import com.zyumlik.springboot.alphaprintexpress.service.PaperEditorService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperWriteModeException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class PaperWritePolicyTest {
    @Test
    void defaultClosesEveryWriteWithoutRequiringTheProtectedSchema() {
        new ApplicationContextRunner().withUserConfiguration(PaperWritePolicy.class, PaperEditorActivation.class)
                .run(context -> {
                    assertThat(context).hasNotFailed().doesNotHaveBean("paperEditorSchemaGate");
                    var policy = context.getBean(PaperWritePolicy.class);
                    assertThat(policy.protectedEnabled()).isFalse();
                    assertPaused(policy::requireLegacyEdit);
                    assertPaused(policy::requireProtectedEdit);
                    assertPaused(policy::requireCreateOrDelete);
                });
    }

    @Test
    void allFlagCombinationsHaveExactlyThreeValidConfigurations() {
        for (String mode : new String[]{"legacy", "paused", "protected"}) {
            for (boolean enabled : new boolean[]{false, true}) {
                for (boolean drained : new boolean[]{false, true}) {
                    var jdbc = mock(JdbcTemplate.class);
                    new ApplicationContextRunner().withUserConfiguration(PaperWritePolicy.class, PaperEditorActivation.class)
                            .withBean(JdbcTemplate.class, () -> jdbc)
                            .withPropertyValues("ape.papers.write-mode=" + mode,
                                    "ape.papers.protected-editor.enabled=" + enabled,
                                    "ape.papers.protected-editor.legacy-writers-drained=" + drained)
                            .run(context -> {
                                boolean protectedMode = mode.equals("protected");
                                if (enabled != protectedMode || drained != protectedMode) {
                                    assertThat(context).hasFailed().getFailure()
                                            .hasStackTraceContaining("Papers protected mode requires");
                                    verify(jdbc, never()).execute(anyString());
                                } else {
                                    assertThat(context).hasNotFailed();
                                    var policy = context.getBean(PaperWritePolicy.class);
                                    assertThat(policy.protectedEnabled()).isEqualTo(protectedMode);
                                    if (protectedMode) {
                                        verify(jdbc).execute("SELECT version FROM papers WHERE 1 = 0");
                                        policy.requireProtectedEdit();
                                        policy.requireCreateOrDelete();
                                        assertThatThrownBy(policy::requireLegacyEdit).isInstanceOf(PaperWriteModeException.class);
                                    } else if (mode.equals("legacy")) {
                                        policy.requireLegacyEdit();
                                        policy.requireCreateOrDelete();
                                        assertThatThrownBy(policy::requireProtectedEdit).isInstanceOf(PaperWriteModeException.class);
                                    } else {
                                        assertPaused(policy::requireLegacyEdit);
                                        assertPaused(policy::requireProtectedEdit);
                                        assertPaused(policy::requireCreateOrDelete);
                                    }
                                }
                            });
                }
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "LEGACY", "protectd", " legacy", "protected "})
    void invalidModeDoesNotFallBackToLegacy(String mode) {
        new ApplicationContextRunner().withUserConfiguration(PaperWritePolicy.class)
                .withInitializer(context -> context.getEnvironment().getPropertySources().addFirst(
                        new org.springframework.core.env.MapPropertySource("invalid-mode",
                                java.util.Map.of("ape.papers.write-mode", mode))))
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void protectedModeActivatesBothTheApiAndSchemaGateWithAcceptedBooleanValues() {
        var jdbc = mock(JdbcTemplate.class);
        new ApplicationContextRunner().withUserConfiguration(
                        PaperWritePolicy.class, PaperEditorActivation.class, PaperEditorController.class)
                .withBean(JdbcTemplate.class, () -> jdbc)
                .withBean(PaperEditorService.class, () -> mock(PaperEditorService.class))
                .withPropertyValues("ape.papers.write-mode=protected",
                        "ape.papers.protected-editor.enabled=on",
                        "ape.papers.protected-editor.legacy-writers-drained=yes")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(PaperEditorController.class)
                            .hasBean("paperEditorSchemaGate");
                    verify(jdbc).execute("SELECT version FROM papers WHERE 1 = 0");
                });
    }

    @Test
    void formerTwoFlagActivationCannotEnableWritesWithoutAnExplicitMode() {
        new ApplicationContextRunner().withUserConfiguration(PaperWritePolicy.class)
                .withPropertyValues("ape.papers.protected-editor.enabled=true",
                        "ape.papers.protected-editor.legacy-writers-drained=true")
                .run(context -> assertThat(context).hasFailed());
    }

    private static void assertPaused(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(PaperWriteModeException.class,
                error -> assertThat(error.code()).isEqualTo(PaperWriteModeException.Code.PAPER_WRITES_PAUSED));
    }
}
