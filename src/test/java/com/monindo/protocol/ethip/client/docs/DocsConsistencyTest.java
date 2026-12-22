package com.monindo.protocol.ethip.client.docs;

import com.monindo.protocol.ethip.docs.DocChecks;
import java.io.IOException;
import java.net.URISyntaxException;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Documentation consistency of ethip-client (see {@link DocChecks}). */
class DocsConsistencyTest {

    static final List<String> MANDATORY = List.of(
            "README.md",
            "AGENTS.md",
            "NOTICE",
            "LICENSE",
            "docs/README.md",
            "CONTRIBUTING.md",
            "SECURITY.md",
            "docs/explanation/architecture.md",
            "docs/explanation/ethernet-ip-and-cip.md",
            "docs/explanation/io.md",
            "docs/explanation/logix-tags.md",
            "docs/explanation/security.md",
            "docs/how-to/discover-devices.md",
            "docs/how-to/handle-errors.md",
            "docs/how-to/read-and-write-attributes.md",
            "docs/how-to/read-and-write-tags.md",
            "docs/how-to/read-pccc.md",
            "docs/how-to/read-structures.md",
            "docs/how-to/run-io.md",
            "docs/how-to/troubleshoot.md",
            "docs/how-to/report-a-protocol-anomaly.md",
            "docs/how-to/use-a-class3-connection.md",
            "docs/how-to/use-the-async-api.md",
            "docs/how-to/watch-tags.md",
            "docs/tutorials/first-io-connection.md",
            "docs/tutorials/first-steps.md",
            "docs/reference/api-overview.md",
            "docs/reference/glossary.md",
            "docs/reference/status-codes.md",
            "docs/reference/configuration.md",
            "docs/reference/supported-services.md",
            "internal/README.md",
            "internal/compliance/IEC_62443_REQUIREMENTS_MAPPING.md",
            "internal/compliance/RESIDUAL_RISKS.md",
            "internal/ethip/building.md",
            "internal/ethip/feature-matrix.md",
            "internal/ethip/knowledge-base-consumption.md",
            "internal/ethip/requirement-status.csv",
            "internal/ethip/requirements-coverage.md",
            "internal/security/ATTACK_SURFACE.md",
            "internal/security/ERROR_HANDLING.md",
            "internal/security/INPUT_VALIDATION.md",
            "internal/security/RESOURCE_MANAGEMENT.md",
            "internal/security/SECURITY_ARCHITECTURE.md",
            "internal/security/SECURITY_DESIGN_DECISIONS.md",
            "internal/security/SECURITY_REQUIREMENTS.md",
            "internal/security/SECURITY_SCOPE.md",
            "internal/security/SECURITY_TEST_RESULTS.md",
            "internal/security/SECURITY_VERIFICATION_MATRIX.md",
            "internal/security/THREAT_MODEL.md",
            "internal/security/TRUST_BOUNDARIES.md");

    @Test
    void mandatoryDocumentsExistAndAreIndexed() throws IOException {
        DocChecks.mandatoryDocumentsExistAndAreIndexed(MANDATORY);
    }

    @Test
    void linksAndPathsResolve() throws IOException {
        DocChecks.linksAndPathsResolve();
    }

    @Test
    void javaSnippetsAreCompiled() throws IOException {
        DocChecks.javaSnippetsAreCompiled("src/test/java/com/monindo/protocol/ethip/client/docs/examples");
    }

    @Test
    void publicDocumentsStayPublic() throws IOException {
        DocChecks.publicDocumentsStayPublic();
    }

    @Test
    void changelogIsCurrent() throws IOException {
        DocChecks.changelogIsCurrent();
    }

    @Test
    void securityStatusesAgreeAcrossDocuments() throws IOException {
        DocChecks.securityStatusesAgreeAcrossDocuments();
    }

    @Test
    void agentsCommandsMatchTheBuild() throws IOException {
        DocChecks.agentsCommandsMatchTheBuild(List.of("`mvn -B install`", "`mvn -B verify -Psecurity-scan`",
                        "-Dtest=RequirementsCoverageTest -Dethip.regen=true", "-Dethip.kb.optional=true"),
                List.of("src/test/java/com/monindo/protocol/ethip/client/docs/RequirementsCoverageTest.java"));
    }

    @Test
    void javadocSnippetsAreTested() throws IOException {
        DocChecks.javadocSnippetsAreTested();
    }

    @Test
    void javadocLinkToCommonIsCurrent() throws IOException, URISyntaxException {
        DocChecks.javadocLinkToCommonIsCurrent();
    }
}
