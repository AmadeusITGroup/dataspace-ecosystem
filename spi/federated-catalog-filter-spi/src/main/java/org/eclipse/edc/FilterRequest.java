package org.eclipse.edc;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import org.eclipse.edc.dse.common.query.DseQuerySpec;
import org.eclipse.edc.spi.iam.TokenRepresentation;
import org.eclipse.edc.spi.query.QuerySpec;

/**
 * Body the control plane sends to the authority catalog filter. The query is read back as a {@link DseQuerySpec} so its
 * DSE fields survive the hop; a plain {@link QuerySpec} body reads the same.
 */
public record FilterRequest(TokenRepresentation tokenRepresentation, String participantDid,
                            @JsonDeserialize(as = DseQuerySpec.class) QuerySpec query) {
}