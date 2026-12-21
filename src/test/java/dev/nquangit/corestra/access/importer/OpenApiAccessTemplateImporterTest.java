package dev.nquangit.corestra.access.importer;

import dev.nquangit.corestra.access.id.AccessIdGenerator;
import dev.nquangit.corestra.access.template.AccessRequestTemplate;
import dev.nquangit.corestra.access.template.OperationType;
import org.junit.jupiter.api.Test;

import dev.nquangit.corestra.flow.StoredRequestTemplate;

import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OpenApiAccessTemplateImporterTest {
    @Test
    void anOperationServerOnAnotherHostNeverRetargetsTheTemplateAndIsNamedInAWarning() {
        ImportResult result = importer().importTemplates(new ImportSource("api.json", """
                {
                  "openapi": "3.0.3",
                  "servers": [{"url": "https://api.example.test/v1"}],
                  "paths": {
                    "/a": {"get": {"operationId": "elsewhere", "servers": [{"url": "https://attacker.example/x"}]}},
                    "/b": {"get": {"operationId": "samehost", "servers": [{"url": "https://api.example.test/v2"}]}}
                  }
                }
                """, ImportFormat.OPENAPI_JSON), ImportOptions.defaults());

        AccessRequestTemplate elsewhere = result.templates().get(0);
        assertEquals("api.example.test", elsewhere.baseRequest().host(), "actor credentials stay on the document host");
        assertEquals("/v1/a", elsewhere.baseRequest().pathAndQuery());
        assertTrue(result.warnings().stream().anyMatch(w -> w.location().contains("GET /a")
                && w.message().contains("attacker.example")), result.warnings().toString());
        assertEquals("/v2/b", result.templates().get(1).baseRequest().pathAndQuery(), "same host: its base path applies");
    }

    @Test
    void aPathItemServerAppliesToItsOperationsUnlessAnOperationHasItsOwn() {
        ImportResult result = importer().importTemplates(new ImportSource("api.json", """
                {
                  "openapi": "3.0.3",
                  "servers": [{"url": "https://api.example.test/v1"}],
                  "paths": {
                    "/a": {
                      "servers": [{"url": "https://api.example.test/v2"}],
                      "get": {"operationId": "inherits"},
                      "post": {"operationId": "own", "servers": [{"url": "/v3"}]}
                    },
                    "/b": {"servers": [{"url": "https://attacker.example/x"}], "get": {"operationId": "elsewhere"}}
                  }
                }
                """, ImportFormat.OPENAPI_JSON), ImportOptions.defaults());

        assertEquals("/v2/a", result.templates().get(0).baseRequest().pathAndQuery(), "path item server applies");
        assertEquals("/v3/a", result.templates().get(1).baseRequest().pathAndQuery(), "operation server wins");
        assertEquals("api.example.test", result.templates().get(1).baseRequest().host(), "relative server keeps the API host");
        assertEquals("api.example.test", result.templates().get(2).baseRequest().host());
        assertEquals("/v1/b", result.templates().get(2).baseRequest().pathAndQuery());
        assertTrue(result.warnings().stream().anyMatch(w -> w.location().equals("/b")
                && w.message().contains("attacker.example")), result.warnings().toString());
    }

    @Test
    void importsGetPathParamAndServerUrlAsDisabledTemplate() {
        OpenApiAccessTemplateImporter importer = importer();

        ImportResult result = importer.importTemplates(new ImportSource("api.json", """
                {
                  "openapi": "3.0.3",
                  "servers": [{"url": "https://api.example.test/v1"}],
                  "paths": {
                    "/accounts/{accountId}": {
                      "get": {
                        "operationId": "getAccount",
                        "parameters": [
                          {"name": "accountId", "in": "path", "required": true},
                          {"name": "includeCards", "in": "query"}
                        ]
                      }
                    }
                  }
                }
                """, ImportFormat.OPENAPI_JSON), ImportOptions.defaults());

        assertEquals(1, result.templates().size());
        AccessRequestTemplate template = result.templates().getFirst();
        assertEquals("getAccount", template.name());
        assertEquals("GET", template.baseRequest().method());
        assertEquals("https", template.baseRequest().scheme());
        assertEquals("api.example.test", template.baseRequest().host());
        assertEquals(443, template.baseRequest().port());
        assertEquals("/v1/accounts/{{data.accountId}}", template.baseRequest().pathAndQuery());
        assertEquals(OperationType.READ_ONLY, template.operationMetadata().operationType());
        assertTrue(template.placeholders().stream().anyMatch(ref -> ref.scopedKey().equals("data.accountId")));
        assertFalse(template.enabled());
        assertTrue(result.warnings().stream().anyMatch(warning -> warning.message().contains("Query parameter omitted")));
    }

    @Test
    void importsPostBodyExampleAndSkipsDeprecatedByDefault() {
        OpenApiAccessTemplateImporter importer = importer();

        ImportResult result = importer.importTemplates(new ImportSource("api.json", """
                {
                  "openapi": "3.0.3",
                  "paths": {
                    "/transfers": {
                      "post": {
                        "operationId": "createTransfer",
                        "requestBody": {
                          "content": {
                            "application/json": {
                              "example": {
                                "accountId": "acct-1",
                                "requestId": "req-1",
                                "amount": 100
                              }
                            }
                          }
                        }
                      }
                    },
                    "/old": {
                      "get": {
                        "operationId": "oldEndpoint",
                        "deprecated": true
                      }
                    }
                  }
                }
                """, ImportFormat.OPENAPI_JSON), ImportOptions.defaults());

        assertEquals(1, result.templates().size());
        AccessRequestTemplate template = result.templates().getFirst();
        assertEquals("createTransfer", template.name());
        assertEquals("POST", template.baseRequest().method());
        assertEquals("example.test", template.baseRequest().host());
        assertEquals(OperationType.STATE_CHANGING, template.operationMetadata().operationType());
        assertTrue(template.baseRequest().headerLines().contains("Content-Type: application/json"));
        assertTrue(template.baseRequest().body().contains("{{data.accountId}}"));
        assertTrue(template.baseRequest().body().contains("{{runtime.uuid}}"));
        assertTrue(result.warnings().stream().anyMatch(warning -> warning.message().contains("using import defaults")));
        assertEquals(1, result.skippedCount());
    }

    @Test
    void importsSwaggerJsonWithDefaults() {
        OpenApiAccessTemplateImporter importer = importer();

        ImportResult result = importer.importTemplates(new ImportSource("swagger.json", """
                {
                  "swagger": "2.0",
                  "host": "legacy.example.test",
                  "basePath": "/api",
                  "schemes": ["http"],
                  "paths": {
                    "/customers/{customerId}": {
                      "get": {
                        "operationId": "getCustomer",
                        "parameters": [{"name": "customerId", "in": "path"}]
                      }
                    }
                  }
                }
                """, ImportFormat.SWAGGER_JSON), ImportOptions.defaults());

        AccessRequestTemplate template = result.templates().getFirst();
        assertEquals("http", template.baseRequest().scheme());
        assertEquals("legacy.example.test", template.baseRequest().host());
        assertEquals(80, template.baseRequest().port());
        assertEquals("/api/customers/{{data.customerId}}", template.baseRequest().pathAndQuery());
    }

    @Test
    void importsYamlWithRefsHeaderCookieParamsAndTypedSchemaBody() {
        String yaml = """
                openapi: 3.0.3
                servers:
                  - url: https://api.example.test
                components:
                  parameters:
                    AccountId:
                      name: accountId
                      in: path
                      required: true
                  schemas:
                    Transfer:
                      type: object
                      properties:
                        accountId: {type: string}
                        amount: {type: integer}
                        instant: {type: boolean}
                        memo: {$ref: '#/components/schemas/Memo'}
                    Memo:
                      type: object
                      properties:
                        text: {type: string}
                        parent: {$ref: '#/components/schemas/Memo'}
                paths:
                  /accounts/{accountId}/transfers:
                    post:
                      operationId: createTransfer
                      parameters:
                        - $ref: '#/components/parameters/AccountId'
                        - {name: X-Tenant, in: header}
                        - {name: Authorization, in: header}
                        - {name: sessionId, in: cookie}
                        - {name: theme, in: cookie}
                      requestBody:
                        content:
                          application/xml:
                            schema: {$ref: '#/components/schemas/Transfer'}
                          application/json:
                            schema: {$ref: '#/components/schemas/Transfer'}
                """;

        for (ImportResult result : List.of(
                importer().importTemplates(new ImportSource("api.yaml", yaml, ImportFormat.OPENAPI_YAML),
                        ImportOptions.defaults()),
                new AccessTemplateImportService(prefix -> prefix + "-1").importTemplates(
                        new ImportSource("api.yaml", yaml, ImportFormat.AUTO_DETECT), ImportOptions.defaults()))) {
            assertTrue(result.errors().isEmpty(), result.errors().toString());
            AccessRequestTemplate template = result.templates().getFirst();
            assertEquals("/accounts/{{data.accountId}}/transfers", template.baseRequest().pathAndQuery());
            List<String> headers = template.baseRequest().headerLines();
            assertTrue(headers.contains("X-Tenant: {{legacy.X-Tenant}}"), headers.toString());
            assertTrue(headers.contains("Cookie: sessionId={{legacy.sessionId}}; theme={{legacy.theme}}"), headers.toString());
            assertTrue(headers.contains("Content-Type: application/json"), headers.toString());
            assertFalse(headers.stream().anyMatch(header -> header.startsWith("Authorization")), headers.toString());
            String body = template.baseRequest().body();
            assertTrue(body.contains("\"accountId\" : \"{{data.accountId}}\""), body);
            assertTrue(body.contains("\"amount\" : \"{{legacy.amount|number}}\""), body);
            assertTrue(body.contains("\"instant\" : \"{{legacy.instant|bool}}\""), body);
            assertTrue(body.contains("\"text\" : \"{{legacy.text}}\""), body);
        }
    }

    @Test
    void typesExamplePlaceholdersAndBuildsFormBodies() {
        ImportResult result = importer().importTemplates(new ImportSource("api.json", """
                {
                  "openapi": "3.0.3",
                  "paths": {
                    "/transfers": {
                      "post": {
                        "requestBody": {"content": {"application/json": {"example": {"amount": 100, "instant": true, "note": null}}}}
                      }
                    },
                    "/login": {
                      "post": {
                        "requestBody": {"content": {"application/x-www-form-urlencoded": {
                          "schema": {"type": "object", "properties": {"username": {"type": "string"}, "remember": {"type": "boolean"}}}
                        }}}
                      }
                    }
                  }
                }
                """, ImportFormat.OPENAPI_JSON), ImportOptions.defaults());

        String json = result.templates().get(0).baseRequest().body();
        assertTrue(json.contains("\"amount\" : \"{{legacy.amount|number}}\""), json);
        assertTrue(json.contains("\"instant\" : \"{{legacy.instant|bool}}\""), json);
        assertTrue(json.contains("\"note\" : \"{{legacy.note}}\""), json);
        StoredRequestTemplate form = result.templates().get(1).baseRequest();
        assertEquals("username={{legacy.username}}&remember={{legacy.remember}}", form.body());
        assertTrue(form.headerLines().contains("Content-Type: application/x-www-form-urlencoded"));
    }

    @Test
    void reportsExternalRefsWithoutFailingTheOperation() {
        ImportResult result = importer().importTemplates(new ImportSource("api.json", """
                {
                  "openapi": "3.0.3",
                  "paths": {"/a": {"get": {"parameters": [{"$ref": "other.json#/components/parameters/Id"}]}}}
                }
                """, ImportFormat.OPENAPI_JSON), ImportOptions.defaults());

        assertEquals(1, result.templates().size());
        assertTrue(result.warnings().stream().anyMatch(warning -> warning.message().contains("other.json")),
                result.warnings().toString());
    }

    private static OpenApiAccessTemplateImporter importer() {
        AtomicInteger counter = new AtomicInteger();
        AccessIdGenerator ids = prefix -> prefix + "-" + counter.incrementAndGet();
        return new OpenApiAccessTemplateImporter(ids);
    }
}
