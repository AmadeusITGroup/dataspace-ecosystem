# Control Plane Federated Catalog Filter

This module provides a participant-facing API that enables participants to retrieve a filtered view of the federated catalog based on their credentials and access rights. It integrates with an authority service that performs the actual filtering logic.

## Overview

The federated catalog filter extension allows participants to query a centralized authority service to obtain a personalized catalog view containing only the assets and offerings they are authorized to access. The filtering is based on verifiable credentials presented by the participant during the request.

## Architecture

The system follows a distributed authorization model:
1. **Participant** - Requests filtered catalog view
2. **Control Plane** - This extension handles the request
3. **Authority Service (catalog filter)** - Performs credential validation and catalog filtering
4. **Identity Hub** - Provides verifiable credentials for the participant

## Components

### Extension Layer

#### `FederatedCatalogFilteringExtension`
The main extension that bootstraps the catalog filtering capability:
- Registers the catalog filtering REST API controller
- Configures the authority DID for catalog filtering service discovery
- Injects required services (IdentityService, DidResolverRegistry, WebService)
- Exposes the API on the Management API context

**Configuration:**
- `dse.authority.did` - The DID of the authority service (required)

### REST API Layer

#### `CatalogFilteringController`
REST controller that exposes the catalog filtering endpoint:
- **Path**: `/v4/catalogs/request` on the management API (`POST /api/management/v4/catalogs/request`). This is a
  DSE path: the upstream federated catalog query API uses `/v4/catalogs/request`, and the two never share a path.
- **Method**: POST
- **Authentication**: Supports Bearer token and API key authentication
- **Response**: the catalog filter's reply, as is (see [Filtered Catalog Response](#filtered-catalog-response))

**Process Flow:**
1. Validates and transforms the optional management v4 `QuerySpec`
2. Resolves the authority's catalog filter service URL from its DID document
3. Generates a verifiable credential claim token using the participant's identity
4. Sends a filter request to the authority service
5. Returns the filter's reply to the caller unchanged: same HTTP status, same `Content-Type`, same body. The control
   plane does not parse, expand or re-compact it.

#### `FederatedCatalogFilteringApiV2`
OpenAPI interface definition for the catalog filtering API:
- Provides Swagger/OpenAPI documentation
- Defines security schemes (Bearer token, API key)
- Documents response codes and behaviors

### DID Resolution Layer

#### `AuthorityCatalogDidResolver`
Resolves the catalog filter service endpoint from the authority's DID document:
- Queries the DID resolver registry for the authority's DID document
- Locates the service endpoint with type `FederatedCatalogFilterService`
- Returns the service URL for making filter requests

### Data Model

#### `FilterRequest`
Request payload sent to the authority service:
- **tokenRepresentation** - `TokenRepresentation` containing the participant's verifiable credentials token
- **participantDid** - The DID of the requesting participant
- **query** - The `QuerySpec` of the API request (`QuerySpec.none()` when the request has no body)

## How It Works

### End-to-End Flow

1. **API Request** (management API v4, same request body as the federated catalog `POST /v4/catalogs/request`):
   ```
   POST /api/management/v4/catalogs/request
   Content-Type: application/json
   {
     "@context": { "@vocab": "https://w3id.org/edc/v0.0.1/ns/" },
     "@type": "QuerySpec",
     "limit": 50
   }
   ```
   The body is optional (no body = default `QuerySpec`). A present body must have the compact `@type` `QuerySpec`:
   a missing `@type`, an expanded IRI (`https://w3id.org/edc/v0.0.1/ns/QuerySpec`) or another type returns `400`.

2. **Authority Service Discovery**:
   - Resolves authority DID document
   - Extracts `FederatedCatalogFilterService` endpoint URL

3. **Credential Token Generation**:
   - Creates JWT token with participant identity claims
   - Includes scope `org.eclipse.dse.vc.type:VerifiableCredential:read` for credential access
   - Obtains verifiable credentials claim token from Identity Hub via `IdentityService`

4. **Filter Request**:
   ```
   POST <authority-service-url>
   Content-Type: application/json
   {
     "tokenRepresentation": { "token": "Bearer ..." },
     "participantDid": "did:web:participant.example",
     "query": { "offset": 0, "limit": 50, "filterExpression": [], "sortOrder": "ASC" }
   }
   ```

5. **Filtered Catalog Response**:
   - Authority validates credentials
   - Queries the federated catalog with the `QuerySpec` and removes the datasets the participant may not see (dataset policies)
   - Returns the federated catalog reply without those datasets; the control plane returns this reply as is

### Filtered Catalog Response

The response is the federated catalog management v4 reply (`POST /v4/catalogs/request` of the federated catalog),
unchanged apart from the datasets this participant may not see, which the catalog filter removes. It has the same
structure as the federated catalog reply: compacted with the EDC management context
(`https://w3id.org/edc/connector/management/v2`) and the DSE prefixes (`dse`, `dse-policy`, `skos`, `prov`, `adms`).
That context has no `@vocab` and no ODRL terms, so ODRL keys are full IRIs, the DSP 2025-1 `participantId` is a full
IRI with an `@id` node, and a single value (e.g. one dataset, one offer) is an object rather than an array.
Shortened example:

```json
[
  {
    "@id": "6a91ff6f-c290-43a0-b4ca-d1a748166a60",
    "@type": "dcat:Catalog",
    "https://w3id.org/dspace/2025/1/participantId": { "@id": "did:web:provider-identityhub:api:did" },
    "edc:originator": "https://provider-controlplane:8282/api/dsp/2025-1",
    "dcat:service": { "@id": "...", "@type": "dcat:DataService", "dcat:endpointDescription": "dspace:connector",
                      "dcat:endpointURL": "https://provider-controlplane:8282/api/dsp/2025-1" },
    "dcat:dataset": [
      {
        "@id": "rest-api",
        "@type": "dcat:Dataset",
        "edc:id": "rest-api",
        "edc:createdAt": "2026-11-17T14:06:54.194Z",
        "http://www.w3.org/ns/odrl/2/hasPolicy": {
          "@id": "<offer id>",
          "@type": "http://www.w3.org/ns/odrl/2/Offer",
          "http://www.w3.org/ns/odrl/2/permission": {
            "http://www.w3.org/ns/odrl/2/action": { "@id": "http://www.w3.org/ns/odrl/2/use" },
            "http://www.w3.org/ns/odrl/2/constraint": {
              "http://www.w3.org/ns/odrl/2/leftOperand": { "@id": "dse-policy:Membership" },
              "http://www.w3.org/ns/odrl/2/operator": { "@id": "http://www.w3.org/ns/odrl/2/eq" },
              "http://www.w3.org/ns/odrl/2/rightOperand": "active"
            }
          },
          "http://www.w3.org/ns/odrl/2/prohibition": [],
          "http://www.w3.org/ns/odrl/2/obligation": []
        },
        "dcat:distribution": [
          { "@type": "dcat:Distribution", "dct:format": { "@id": "HttpData-PULL" },
            "dcat:accessService": { "@id": "...", "@type": "dcat:DataService", "dcat:endpointDescription": "dspace:connector",
                                    "dcat:endpointURL": "https://provider-controlplane:8282/api/dsp/2025-1" } }
        ]
      }
    ],
    "dcat:themeTaxonomy": { "@id": "urn:dse:taxonomy", "@type": "skos:ConceptScheme", "skos:hasTopConcept": { "...": "..." } },
    "@context": [
      "https://w3id.org/edc/connector/management/v2",
      { "dse": "https://w3id.org/dse/v0.0.1/ns/", "dse-policy": "https://w3id.org/dse/policy/",
        "prov": "http://www.w3.org/ns/prov#", "skos": "http://www.w3.org/2004/02/skos/core#", "adms": "http://www.w3.org/ns/adms#" }
    ]
  }
]
```

The participant's own catalog is returned as the federated catalog has it. In another participant's catalog, a dataset
is removed when the participant does not satisfy one of its offers (catalog discovery policies); every other key of the
catalog and of the remaining datasets is kept as the federated catalog wrote it. After the removal the datasets have the form the federated
catalog (EDC compaction) gives them: none left = no `dcat:dataset` key (never an empty array), one = an object, several =
an array.

The filter works as an allow-list: it keeps a dataset (or nested `dcat:catalog`) entry only if its `@id`, expanded in the
context of the catalog, is the id of a dataset that was evaluated and passed. So the result does not depend on how the
id is compacted (`asset-1`, `edc:asset-1`, a full IRI), and an entry that cannot be matched is hidden, not shown. A
catalog that the transformer cannot read is dropped.

### Token Generation

The extension generates a JWT token with the following claims:

| Claim | Description | Value |
|-------|-------------|-------|
| `iss` | Issuer | Participant's DID |
| `sub` | Subject | Participant's DID |
| `jti` | JWT ID | Random UUID |
| `iat` | Issued At | Current timestamp |
| `exp` | Expiration | 1 hour from now |
| `scope` | Access Scope | `org.eclipse.dse.vc.type:VerifiableCredential:read` |
| `aud` | Audience | Authority DID |

### Credential Scope

The extension requests all verifiable credentials:
- **Scope**: `org.eclipse.dse.vc.type:VerifiableCredential:read`
- This allows the authority to validate:
  - MembershipCredentials
  - DomainCredentials

## Error Handling

Once the catalog filter replies, its status, `Content-Type` and body are forwarded unchanged, errors included. The
filter writes its errors with the EDC exception mappers, so they have the EDC JSON error body
(`[{"message": ..., "type": ..., "path": ..., "invalidValue": ...}]`):

| Filter reply | Control plane response |
|---|---|
| `200` with the catalogs | `200`, same body |
| `400` `InvalidRequest`: no participant token in the filter request, or the federated catalog rejected the query with `400` (its messages are kept) | same status, same body |
| `403` `NotAuthorized`: the participant token is rejected, or the federated catalog answered `403`; `401` / `409`: the federated catalog answered that status (its messages are kept) | same status, same body |
| `502` `BadGateway`: the federated catalog URL cannot be resolved from the authority DID document, the federated catalog cannot be reached, or it answered a status that has no upstream exception that keeps the federated catalog message (`ObjectNotFoundException` has a fixed text), e.g. `404`, `500`, `503`; the message names that status | `502`, same body |
| `500`: unexpected filter error (EDC sets no entity, so the body is the Jetty error page) | `500`, same body |

A sort field that the datasets do not have is rejected by the federated catalog before the query (DSE `v4:QuerySpec`
validator of `federated-catalog-cache`): `400` `ValidationFailure` with the message
`Cannot sort by '<field>': field does not exist in Dataset`. The filter keeps the status and the message (`400`
`InvalidRequest`), and the control plane returns that reply as is.

Before the filter replies, the EDC error mapping applies:

| Failure | Status | Body |
|---|---|---|
| Request body is not a v4 `QuerySpec` (missing, expanded or wrong `@type`) | `400` | EDC error (`InvalidRequest` / `ValidationFailure`) |
| Filter URL cannot be resolved: authority DID not resolvable, or no `FederatedCatalogFilterService` service in its DID document | `502` | EDC error, `"type": "BadGateway"`, message `Could not resolve the authority catalog filter url: ...` |
| Filter not reachable (connection refused or reset, connect timeout, TLS failure, invalid URL in the DID document) | `502` | EDC error, `"type": "BadGateway"`, message `Could not reach the authority catalog filter <url>: ...` |
| Credentials token cannot be obtained (`IdentityService`/STS) | `500` | no EDC error (EDC unexpected-exception mapping: no entity, Jetty error page) |

## Security Considerations

### Authentication
- API requires authentication (Bearer token or API key)
- Tokens are validated by the EDC framework before reaching the controller

### Authorization
- The authority service performs actual authorization
- Filtering is based on verifiable credentials presented
- Participants only see assets they have access to

### Token Security
- JWT tokens have 1-hour expiration
- Each request generates a new token with unique `jti`
- Tokens are signed by the participant's private key

## Dependencies

- **EDC IAM SPI** - Identity and token management
- **EDC DID SPI** - DID resolution and document processing
- **EDC Web SPI** - REST API framework
- **Jackson** - JSON serialization/deserialization
- **Jakarta REST** - JAX-RS annotations
