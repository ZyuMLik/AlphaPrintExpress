package com.zyumlik.springboot.alphaprintexpress.config;

import com.zyumlik.springboot.alphaprintexpress.service.PaperWriteModeException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import static com.zyumlik.springboot.alphaprintexpress.service.PaperWriteModeException.Code.*;

/** Immutable admission policy for this process; draining other writers is an operational prerequisite. */
@Component
public class PaperWritePolicy {
    public enum Mode { LEGACY, PAUSED, PROTECTED }

    private final Mode mode;

    public PaperWritePolicy(@Value("${ape.papers.write-mode:paused}") String configuredMode,
            @Value("${ape.papers.protected-editor.enabled:false}") boolean editorEnabled,
            @Value("${ape.papers.protected-editor.legacy-writers-drained:false}") boolean writersDrained) {
        mode = switch (configuredMode) {
            case "legacy" -> Mode.LEGACY;
            case "paused" -> Mode.PAUSED;
            case "protected" -> Mode.PROTECTED;
            default -> throw new IllegalStateException("ape.papers.write-mode must be legacy, paused or protected");
        };
        if (editorEnabled != protectedEnabled() || writersDrained != protectedEnabled()) {
            throw new IllegalStateException("Papers protected mode requires enabled=true and legacy-writers-drained=true; "
                    + "legacy/paused require both flags false");
        }
    }

    public boolean protectedEnabled() {
        return mode == Mode.PROTECTED;
    }

    public boolean legacyEditEnabled() {
        return mode == Mode.LEGACY;
    }

    public boolean createOrDeleteEnabled() {
        return mode != Mode.PAUSED;
    }

    public void requireCreateOrDelete() {
        if (!createOrDeleteEnabled()) {
            throw new PaperWriteModeException(PAPER_WRITES_PAUSED, "Запись бумаги временно приостановлена.");
        }
    }

    public void requireLegacyEdit() {
        requireCreateOrDelete();
        if (!legacyEditEnabled()) {
            throw new PaperWriteModeException(PAPER_LEGACY_WRITE_DISABLED,
                    "Старое редактирование отключено. Используйте защищённый редактор бумаги.");
        }
    }

    public void requireProtectedEdit() {
        requireCreateOrDelete();
        if (!protectedEnabled()) {
            throw new PaperWriteModeException(PAPER_PROTECTED_WRITE_DISABLED, "Защищённый редактор бумаги выключен.");
        }
    }
}
