package de.nemeses.spring.bpmn.camunda7;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;

import de.nemeses.spring.bpmn.BpmnParseException;
import de.nemeses.spring.bpmn.BpmnParser;
import de.nemeses.spring.bpmn.ProcessDefinitionRegistrar;
import de.nemeses.spring.bpmn.camunda7.api.DeploymentApi;
import de.nemeses.spring.bpmn.camunda7.model.DeploymentWithDefinitionsDto;
import de.nemeses.spring.bpmn.camunda7.model.ProcessDefinitionDto;
import de.nemeses.spring.bpmn.model.bpmn20.Definitions;
import de.nemeses.spring.bpmn.model.bpmn20.Process;
import de.nemeses.spring.bpmn.model.bpmn20.RootElement;
import de.nemeses.spring.bpmn.repository.NoSuchProcessDefinitionException;
import de.nemeses.spring.bpmn.repository.ProcessDefinition;
import de.nemeses.spring.bpmn.repository.ProcessDefinitionService;
import de.nemeses.spring.bpmn.rest.BpmnRestProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.xml.bind.JAXBElement;

/**
 * {@code POST /deployment/create}: deploys the BPMN documents of a multipart request, as Camunda Modeler and other
 * Camunda clients send them, only if {@code spring.bpmn.rest.deployment-enabled} is {@code true}, else {@code 403
 * Forbidden}.
 * <p>
 * Every file part whose name ends with {@code .bpmn} or {@code .bpmn20.xml} is parsed, and each {@code process} of it
 * is registered under its name (or id) with the whole document as XML, like {@code ProcessDefinitionRegistrar} does,
 * unless the latest version has the same MD5 hash. So duplicate filtering is always on: {@code deployedProcessDefinitions}
 * holds only the new versions, by their Camunda id. A request without file parts answers {@code 400}; other resources
 * (DMN, forms, images) and the parameters {@code tenant-id} and {@code deployment-activation-time} answer
 * {@code 501}.
 * <p>
 * The engine has no deployments: the response has no {@code id} and there is nothing to read with
 * {@code GET /deployment/{id}}, which answers {@code 501} like all other operations of the interface.
 */
@RestController
@SuppressWarnings({ "PMD.CouplingBetweenObjects", "PMD.ExcessiveImports" })
class DeploymentAdapter implements DeploymentApi {

    private static final String CREATE = "POST /deployment/create";
    private static final Set<String> PARAMETERS = Set.of("deployment-name", "deployment-source",
            "deploy-changed-only", "enable-duplicate-filtering");

    private final ProcessDefinitionService definitions;
    private final DefinitionVersions versions;
    private final BpmnParser parser;
    private final BpmnRestProperties properties;

    DeploymentAdapter(
            final ProcessDefinitionService definitions,
            final DefinitionVersions versions,
            final BpmnParser parser,
            final BpmnRestProperties properties) {
        this.definitions = definitions;
        this.versions = versions;
        this.parser = parser;
        this.properties = properties;
    }

    @Override
    @SuppressWarnings({ "checkstyle:ParameterNumber", "PMD.ExcessiveParameterList" })
    public ResponseEntity<DeploymentWithDefinitionsDto> createDeployment(final String tenantId,
            final String deploymentSource, final Boolean deployChangedOnly, final Boolean enableDuplicateFiltering,
            final String deploymentName, final String deploymentActivationTime, final MultipartFile data,
            final HttpServletRequest servletRequest)
            throws BpmnParseException, NoSuchProcessDefinitionException, IOException {
        if (!this.properties.deploymentEnabled()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Deployment is disabled (spring.bpmn.rest.deployment-enabled).");
        }
        Camunda7Requests.supported(servletRequest, CREATE, PARAMETERS);
        final Map<String, String> documents = DeploymentAdapter.documents(servletRequest);
        final Map<String, Definitions> parsed = new LinkedHashMap<>();
        for (final Map.Entry<String, String> document : documents.entrySet()) {
            parsed.put(document.getKey(), this.parser.parse(new ByteArrayInputStream(
                    document.getValue().getBytes(StandardCharsets.UTF_8))));
        }
        final Collection<ProcessDefinition> registered = new ArrayList<>();
        for (final Map.Entry<String, Definitions> document : parsed.entrySet()) {
            registered.addAll(this.register(document.getKey(), documents.get(document.getKey()),
                    document.getValue()));
        }
        final DefinitionVersions.DefinitionIds ids = this.versions.ids();
        final Map<String, ProcessDefinitionDto> deployed = new LinkedHashMap<>();
        for (final ProcessDefinition definition : registered) {
            final ProcessDefinitionDto dto = ids.dto(definition)
                    .resource(DeploymentAdapter.resource(definition, documents));
            deployed.put(dto.getId(), dto);
        }
        return ResponseEntity.ok(new DeploymentWithDefinitionsDto()
                .name(deploymentName)
                .source(deploymentSource)
                .deploymentTime(Camunda7Requests.date(new Date()))
                .links(List.of())
                .deployedProcessDefinitions(deployed));
    }

    /**
     * @return the BPMN documents of the file parts by file name, in the order of the request
     */
    private static Map<String, String> documents(final HttpServletRequest request) throws IOException {
        final Map<String, String> documents = new LinkedHashMap<>();
        if (request instanceof final MultipartHttpServletRequest multipart) {
            final List<String> unsupported = new ArrayList<>();
            for (final MultipartFile file : multipart.getMultiFileMap().values().stream().flatMap(List::stream)
                    .toList()) {
                final String original = file.getOriginalFilename();
                final String name = original == null || original.isBlank() ? file.getName() : original;
                final String lowerCase = name.toLowerCase(Locale.ROOT);
                if (lowerCase.endsWith(".bpmn") || lowerCase.endsWith(".bpmn20.xml")) {
                    documents.put(name, new String(file.getBytes(), StandardCharsets.UTF_8));
                } else {
                    unsupported.add("resource '" + name + "' (only BPMN resources are deployed)");
                }
            }
            Camunda7Requests.unsupportedMembers(CREATE, unsupported);
        }
        if (documents.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "No deployment resources contained in the form upload.");
        }
        return documents;
    }

    /**
     * Registers each process of a document, unless its latest version is unchanged.
     *
     * @return the registered new versions
     */
    private Collection<ProcessDefinition> register(final String resource, final String xml,
            final Definitions document) throws BpmnParseException, NoSuchProcessDefinitionException {
        final Collection<ProcessDefinition> registered = new ArrayList<>();
        for (final JAXBElement<? extends RootElement> element : document.getRootElement()) {
            if (element.getValue() instanceof final Process process) {
                final String name = ProcessDefinitionRegistrar.processName(process);
                final ProcessDefinition definition = new DeployedDefinition(name, xml);
                if (!this.unchanged(definition)) {
                    this.definitions.register(definition);
                    LoggerFactory.getLogger(this.getClass()).info("Deployed process definition {} from {}", name,
                            resource);
                    registered.add(this.definitions.retrieveLatest(name));
                }
            }
        }
        if (registered.isEmpty() && document.getRootElement().stream()
                .noneMatch(element -> element.getValue() instanceof Process)) {
            throw new BpmnParseException("The BPMN document " + resource + " contains no process.", null);
        }
        return registered;
    }

    private boolean unchanged(final ProcessDefinition definition) {
        try {
            return this.definitions.retrieveLatest(definition.name()).md5Hash().equals(definition.md5Hash());
        } catch (final NoSuchProcessDefinitionException e) {
            return false;
        }
    }

    /**
     * @return the file name of the document the definition was deployed from
     */
    private static String resource(final ProcessDefinition definition, final Map<String, String> documents) {
        return documents.entrySet().stream().filter(document -> document.getValue().equals(definition.bpmnXml()))
                .map(Map.Entry::getKey).findFirst().orElse(null);
    }

    /**
     * A deployed process; the repository sets its creation date.
     *
     * @param name the process definition name
     * @param bpmnXml the whole BPMN document
     */
    private record DeployedDefinition(
            String name,
            String bpmnXml) implements ProcessDefinition {

        @Override
        public Date createdDate() {
            return null;
        }
    }
}
