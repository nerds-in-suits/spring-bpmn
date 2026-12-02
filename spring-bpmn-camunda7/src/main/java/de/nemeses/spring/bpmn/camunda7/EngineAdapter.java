package de.nemeses.spring.bpmn.camunda7;

import java.util.List;
import java.util.Optional;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.NativeWebRequest;

import de.nemeses.spring.bpmn.camunda7.api.EngineApi;
import de.nemeses.spring.bpmn.camunda7.api.VersionApi;
import de.nemeses.spring.bpmn.camunda7.model.ProcessEngineDto;
import de.nemeses.spring.bpmn.camunda7.model.VersionDto;
import jakarta.servlet.http.HttpServletRequest;

/**
 * Static answers about the engine:
 * <ul>
 * <li>{@code GET /engine}: one engine named {@code spring.bpmn.camunda7.engine-name};</li>
 * <li>{@code GET /version}: the version of the Camunda 7 REST API this module implements, {@value #VERSION}.</li>
 * </ul>
 * The named-engine paths ({@code /engine/{name}/...}) are not served.
 */
@RestController
class EngineAdapter implements EngineApi, VersionApi {

    /** The version of the specification the interfaces are generated from ({@code camunda-engine-rest-openapi}). */
    static final String VERSION = "7.24.0";

    private final Camunda7Properties properties;

    EngineAdapter(final Camunda7Properties properties) {
        this.properties = properties;
    }

    /**
     * Resolves the conflicting default methods of the interfaces; the generated default methods do not use it.
     */
    @Override
    public Optional<NativeWebRequest> getRequest() {
        return Optional.empty();
    }

    @Override
    public ResponseEntity<List<ProcessEngineDto>> getProcessEngineNames(final HttpServletRequest servletRequest) {
        return ResponseEntity.ok(List.of(new ProcessEngineDto().name(this.properties.engineName())));
    }

    @Override
    public ResponseEntity<VersionDto> getRestAPIVersion(final HttpServletRequest servletRequest) {
        return ResponseEntity.ok(new VersionDto().version(VERSION));
    }
}
