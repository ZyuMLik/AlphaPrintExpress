package com.zyumlik.springboot.alphaprintexpress;

import com.zyumlik.springboot.alphaprintexpress.controller.PaperController;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** Adds draft resources to the loopback MVC lab's existing read-only asset prefix. */
@TestConfiguration(proxyBeanMethods = false)
@Import({ShaktiFactsLab.Assets.class, ShaktiFactsLab.PageMarker.class})
class ShaktiFactsLab {
    @RestController
    @TestComponent
    static class Assets {
        @GetMapping("/js/papers-v2/shakti-lab/{asset}")
        ResponseEntity<Resource> asset(@PathVariable("asset") String asset) {
            String file = switch (asset) {
                case "rotation.mjs" -> "static/js/papers-v2/shakti/rotation.mjs";
                case "ordinary.json" -> "shakti-facts/ordinary.reviewed-draft.json";
                case "special.json" -> "shakti-facts/special.reviewed-draft.json";
                default -> null;
            };
            if (file == null) {
                return ResponseEntity.notFound().build();
            }
            MediaType type = "rotation.mjs".equals(asset)
                    ? MediaType.parseMediaType("text/javascript") : MediaType.APPLICATION_JSON;
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(type)
                    .body(new ClassPathResource(file));
        }
    }

    @ControllerAdvice(assignableTypes = PaperController.class)
    static class PageMarker {
        @ModelAttribute("shaktiFactsLab")
        boolean enabled() {
            return true;
        }
    }
}
