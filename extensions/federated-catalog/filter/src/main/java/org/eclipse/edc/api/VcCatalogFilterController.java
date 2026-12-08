package org.eclipse.edc.api;

import jakarta.json.JsonArray;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.edc.FilterRequest;
import org.eclipse.edc.spi.EdcException;
import org.eclipse.edc.spi.iam.ClaimToken;
import org.eclipse.edc.spi.iam.IdentityService;
import org.eclipse.edc.spi.monitor.Monitor;
import org.eclipse.edc.spi.system.ServiceExtensionContext;
import org.eclipse.edc.util.FederatedCatalogService;
import org.eclipse.edc.util.IdentityServiceValidator;
import org.eclipse.edc.web.spi.exception.InvalidRequestException;
import org.eclipse.edc.web.spi.exception.NotAuthorizedException;

/**
 * Catalog filter endpoint {@code POST /filter}. The reply is the federated catalog's own JSON (management v4
 * compaction) without the datasets the participant may not see. Errors are thrown as EDC exceptions, so the EDC
 * exception mappers that {@code JerseyRestService} registers on the context write the response: the standard EDC JSON
 * error body ({@code [{"message", "type", "path", "invalidValue"}]}) for {@code EdcApiException}s; any other exception is
 * unexpected: {@code 500} without entity (Jetty then writes its error page).
 */
@Path("/filter")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class VcCatalogFilterController implements FederatedCatalogFilterApiV2 {

    private final FederatedCatalogService federatedCatalogService;

    private final IdentityService identityService;
    private final Monitor monitor;
    private final String participantContextId;

    public VcCatalogFilterController(ServiceExtensionContext context, Monitor monitor, FederatedCatalogService catalogService, IdentityService identityService) {
        this.monitor = monitor;
        this.federatedCatalogService = catalogService;
        this.identityService = identityService;
        this.participantContextId = context.getSetting("edc.participant.id", "default-participant");
    }

    @Override
    @POST
    public Response filter(FilterRequest req) {
        if (req == null || req.tokenRepresentation() == null) {
            throw new InvalidRequestException("The catalog filter request must contain the participant token (tokenRepresentation)");
        }
        IdentityServiceValidator validator = new IdentityServiceValidator(identityService, monitor, participantContextId);
        ClaimToken credentials = validator.validate(req.tokenRepresentation());
        if (credentials == null) {
            throw new NotAuthorizedException("The participant token could not be verified");
        }

        var filtered = fetchAndFilterCatalog(credentials, req);
        // a String entity: the JSON-LD interceptor of this context would re-compact a JsonArray with its own contexts
        return Response.ok(filtered.toString(), MediaType.APPLICATION_JSON).build();
    }

    /**
     * EDC exceptions (e.g. the federated catalog error mapped by {@link FederatedCatalogService}) are thrown as they are;
     * any other failure is unexpected and becomes an {@link EdcException} ({@code 500}).
     */
    private JsonArray fetchAndFilterCatalog(ClaimToken credentials, FilterRequest req) {
        try {
            return federatedCatalogService.fetchAndFilterCatalog(credentials, req.participantDid(), req.query());
        } catch (EdcException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new EdcException("Interrupted while processing the catalog filter request", e);
        } catch (Exception e) {
            throw new EdcException("Error processing catalog filter request: " + e.getMessage(), e);
        }
    }

}
