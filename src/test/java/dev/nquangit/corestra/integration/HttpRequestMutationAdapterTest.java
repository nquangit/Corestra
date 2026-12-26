package dev.nquangit.corestra.integration;

import burp.api.montoya.core.ByteArray;
import burp.api.montoya.http.message.HttpHeader;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.internal.MontoyaObjectFactory;
import burp.api.montoya.internal.ObjectFactoryLocator;
import dev.nquangit.corestra.http.csrf.CsrfFields;
import dev.nquangit.corestra.http.csrf.CsrfTokens;
import dev.nquangit.corestra.http.inject.RequestMutationResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.time.Clock;
import java.util.concurrent.atomic.AtomicReference;
import dev.nquangit.corestra.persistence.HttpSendMode;
import dev.nquangit.corestra.session.SessionAuthConfig;
import dev.nquangit.corestra.session.SessionGuard;
import dev.nquangit.corestra.session.SessionInjectionRule;
import dev.nquangit.corestra.session.SessionManager;
import dev.nquangit.corestra.session.SessionProfile;
import dev.nquangit.corestra.session.SessionProfileRepository;
import dev.nquangit.corestra.session.SessionSchedulerConfig;
import dev.nquangit.corestra.session.SessionScope;
import dev.nquangit.corestra.flow.execution.FlowEngine;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.http.inject.InjectionService;
import burp.api.montoya.http.message.responses.HttpResponse;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertFalse;

@ResourceLock("MontoyaObjectFactory")
class HttpRequestMutationAdapterTest {
    private MontoyaObjectFactory previousFactory;

    @Test
    void queryInjectionReachesNativeMutationWithoutReencodingOtherParameters() {
        String path = "/api?param1=replace_me&path=/login.php&dup=1&dup=2&escaped=%2f%20";
        HttpRequest original = request(new RequestState("POST", path, "HTTP/2", "binary\u0000body",
                List.of(header("Host", "example.test"))));
        InjectRule rule = new InjectRule("query", "Query", true, InjectRule.Target.REQUEST_QUERY_PARAMETER,
                "param1", InjectRule.ValueSourceType.VARIABLE, "X", "", InjectRule.WriteStrategy.OVERWRITE);
        var mutation = new InjectionService().apply(List.of(rule), Map.of("X", "new/value"),
                new InjectionService.MutableHttpRequest("POST " + path + " HTTP/2", List.of("Host: example.test"),
                        original.bodyToString()));
        HttpRequest updated = HttpRequestMutationAdapter.apply(original, mutation);
        assertEquals("/api?param1=new%2Fvalue&path=/login.php&dup=1&dup=2&escaped=%2f%20", updated.path());
        assertEquals("binary\u0000body", updated.bodyToString());
        assertEquals("HTTP/2", updated.httpVersion());
        assertEquals("example.test", updated.headerValue("Host"));
    }

    @Test
    void sessionInjectionForwardsOverrideWithTheMutatedRequestAndReleasesGuard() {
        SessionProfileRepository repository = new SessionProfileRepository();
        repository.saveProfile(SessionProfile.general().withConfig("General", SessionScope.custom(List.of()),
                SessionAuthConfig.defaults(), SessionSchedulerConfig.disabled(), List.of(new SessionInjectionRule(
                        "token", true, InjectRule.Target.REQUEST_HEADER, "Authorization", "Bearer actor",
                        InjectRule.WriteStrategy.OVERWRITE, List.of("PROXY"))), List.of()));
        ExtractionService extraction = new ExtractionService();
        HttpResponse response = proxy(HttpResponse.class, (p, method, args) -> null);
        SessionManager manager = new SessionManager(repository, List::of,
                new FlowEngine(extraction, new InjectionService(), request -> response), extraction, Clock.systemUTC());
        AtomicReference<HttpRequest> sent = new AtomicReference<>();
        AtomicReference<HttpSendMode> route = new AtomicReference<>();
        HttpClient delegate = new HttpClient() {
            @Override public HttpResponse send(HttpRequest request) { throw new AssertionError("Override dropped"); }
            @Override public HttpResponse send(HttpRequest request, HttpSendMode mode) {
                sent.set(request);
                route.set(mode);
                return response;
            }
        };
        SessionAwareHttpClient client = new SessionAwareHttpClient(delegate, () -> manager, new InjectionService());
        HttpRequest original = request(new RequestState("GET", "/target", "HTTP/2", "",
                List.of(header("Host", "example.test"))));
        assertSame(response, client.send(original, HttpSendMode.PROXY_PIPELINE));
        assertEquals("Bearer actor", sent.get().headerValue("Authorization"));
        assertEquals(HttpSendMode.PROXY_PIPELINE, route.get());
        assertEquals("HTTP/2", sent.get().httpVersion());
        assertFalse(SessionGuard.isActive());
    }

    @BeforeEach
    void installHeaderFactory() {
        previousFactory = ObjectFactoryLocator.FACTORY;
        ObjectFactoryLocator.FACTORY = proxy(MontoyaObjectFactory.class, (p, method, args) -> {
            if (method.getName().equals("httpHeader") && args.length == 2
                    && args[0] instanceof String name && args[1] instanceof String value) {
                return header(name, value);
            }
            if (method.getName().equals("byteArray") && args[0] instanceof byte[] bytes) return byteArray(bytes);
            throw new UnsupportedOperationException(method.getName());
        });
    }

    @AfterEach
    void restoreFactory() {
        ObjectFactoryLocator.FACTORY = previousFactory;
    }

    @Test
    void nativeMutationPreservesVersionAndVirtualHostAndRefreshesContentLength() {
        HttpRequest original = request(new RequestState(
                "POST", "/upload", "HTTP/2", "abc",
                List.of(header("Host", "virtual.example"), header("Content-Length", "3"))));
        RequestMutationResult mutation = RequestMutationResult.of(
                "POST /upload HTTP/2",
                List.of("Host: virtual.example", "Content-Length: 3", "Authorization: Bearer actor-b"),
                "abcdef",
                List.of());

        HttpRequest updated = HttpRequestMutationAdapter.apply(original, mutation);

        assertEquals("HTTP/2", updated.httpVersion());
        assertEquals("virtual.example", updated.headerValue("Host"));
        assertEquals("Bearer actor-b", updated.headerValue("Authorization"));
        assertEquals("6", updated.headerValue("Content-Length"));
        assertEquals("abcdef", updated.bodyToString());
    }

    @Test
    void noOpMutationReturnsOriginalRequestSoUntouchedBodyBytesRemainUntouched() {
        HttpRequest original = request(new RequestState(
                "POST", "/binary", "HTTP/2", "binary\u0000body",
                List.of(header("Host", "virtual.example"), header("Content-Type", "application/octet-stream"))));
        RequestMutationResult mutation = RequestMutationResult.of(
                "POST /binary HTTP/2",
                List.of("Host: virtual.example", "Content-Type: application/octet-stream"),
                "binary\u0000body",
                List.of());

        assertSame(original, HttpRequestMutationAdapter.apply(original, mutation));
    }

    @Test
    void changedHeadersAreEditedInPlaceAndHostIsNeverRemovedOrReAdded() {
        List<String> calls = new ArrayList<>();
        HttpRequest original = request(new RequestState(
                "GET", "/a", "HTTP/2", "",
                List.of(header("Host", "virtual.example"), header("Accept", "*/*"), header("Cookie", "s=old"),
                        header("X-Gone", "1"), header("X-Dup", "a"), header("X-Dup", "b"))), calls);
        RequestMutationResult mutation = RequestMutationResult.of(
                "GET /a HTTP/2",
                List.of("Host: virtual.example", "Accept: */*", "Cookie: s=new", "X-Dup: c", "X-New: 1"),
                "",
                List.of());

        HttpRequest updated = HttpRequestMutationAdapter.apply(original, mutation);

        assertEquals(List.of("Host: virtual.example", "Accept: */*", "Cookie: s=new", "X-Dup: c", "X-New: 1"),
                updated.headers().stream().map(h -> h.name() + ": " + h.value()).toList());
        assertFalse(calls.stream().anyMatch(call -> call.contains("Host") || call.contains("Accept")), calls.toString());
    }

    @Test
    void aTokenInABinaryUploadChangesWithoutTouchingOneByteOfTheFile() {
        byte[] file = new byte[1024];
        for (int i = 0; i < file.length; i++) file[i] = (byte) (i < 512 ? i : 1023 - i);
        for (String token : List.of("a-much-longer-token", "s", "olt")) {
            CsrfFields fields = new CsrfFields(true, List.of("csrf_token"));
            CsrfTokens tokens = new CsrfTokens(new InjectionService());
            tokens.learn(fields, "example.test", "/", List.of(), List.of("Content-Type: text/html"), "<input name=csrf_token value=" + token + ">");
            byte[] body = upload("old", file);
            List<String> headers = List.of("Content-Type: multipart/form-data; boundary=b", "Content-Length: " + body.length);
            AtomicReference<Object> sent = new AtomicReference<>();
            HttpRequest original = withBytes(request(new RequestState("POST", "/up", "HTTP/1.1", latin1(body),
                    List.of(header("Content-Type", "multipart/form-data; boundary=b"), header("Content-Length", "" + body.length)))), body, sent);

            var applied = tokens.apply(fields, "example.test",
                    new InjectionService.MutableHttpRequest("POST /up HTTP/1.1", headers, original.bodyToString()), (where, name) -> false, false, true).request();
            HttpRequest updated = HttpRequestMutationAdapter.apply(original,
                    RequestMutationResult.of(applied.requestLine(), applied.headers(), applied.body(), List.of()));

            assertArrayEquals(upload(token, file), ((String) sent.get()).getBytes(StandardCharsets.ISO_8859_1));
            assertEquals("" + upload(token, file).length, updated.headerValue("Content-Length"));
        }
    }

    @Test
    void typedTextIsSentAsUtf8AndRawBytesStay() {
        // {body as Burp shows it, edited text, body sent}: ASCII, captured UTF-8, a raw byte beside a typed value
        for (String[] text : List.of(new String[]{"a=old", "a=new", "a=new"}, new String[]{"a=old", "a=Qu\u1ebf \u00fa", "a=Qu\u00e1\u00ba\u00bf \u00c3\u00ba"},
                new String[]{"\u00c3\u00a9 old", "\u00c3\u00a9 \u00fa", "\u00c3\u00a9 \u00c3\u00ba"},
                new String[]{"\u00e9 old", "\u00e9 \u0142", "\u00e9 \u00c5\u0082"})) {
            AtomicReference<Object> sent = new AtomicReference<>();
            HttpRequest original = withBytes(request(new RequestState("POST", "/", "HTTP/1.1", text[0], List.of())),
                    text[0].getBytes(StandardCharsets.ISO_8859_1), sent);
            HttpRequest updated = HttpRequestMutationAdapter.apply(original,
                    RequestMutationResult.of("POST / HTTP/1.1", List.of("X-Name: Qu\u1ebf"), text[1], List.of()));
            assertEquals(text[2], sent.get());
            assertEquals("Qu\u00e1\u00ba\u00bf", updated.headerValue("X-Name"));
        }
        for (String[] edit : List.of(new String[]{"\u00ffaa", "\u00ffaaa"}, new String[]{"\u00ffaaa", "\u00ffa"}, new String[]{"\u00ffa\u00ff", "\u00ff\u00ff"})) {
            AtomicReference<Object> sent = new AtomicReference<>();
            HttpRequest original = withBytes(request(new RequestState("POST", "/", "HTTP/1.1", edit[0], List.of())),
                    edit[0].getBytes(StandardCharsets.ISO_8859_1), sent);
            HttpRequestMutationAdapter.apply(original, RequestMutationResult.of("POST / HTTP/1.1", List.of(), edit[1], List.of()));
            assertEquals(edit[1], sent.get());
        }
    }

    private static byte[] upload(String token, byte[] file) {
        return ("--b\r\nContent-Disposition: form-data; name=\"f\"; filename=\"csrf_token\"\r\n\r\n" + latin1(file)
                + "\r\n--b\r\nContent-Disposition: form-data; name=\"csrf_token\"\r\n\r\n" + token + "\r\n--b--\r\n")
                .getBytes(StandardCharsets.ISO_8859_1);
    }

    private static String latin1(byte[] bytes) {
        return new String(bytes, StandardCharsets.ISO_8859_1);
    }

    /** {@code plain} with body bytes; {@code sent} = what was handed to withBody (text or bytes). */
    private static HttpRequest withBytes(HttpRequest plain, byte[] bytes, AtomicReference<Object> sent) {
        return proxy(HttpRequest.class, (p, method, args) -> {
            if (method.getName().equals("body")) return byteArray(bytes);
            if (method.getName().equals("withBody")) {
                sent.set(args[0]);
                return plain.withBody(args[0] instanceof ByteArray binary ? latin1(binary.getBytes()) : (String) args[0]);
            }
            Object result = method.invoke(plain, args);
            return result instanceof HttpRequest next ? withBytes(next, bytes, sent) : result;
        });
    }

    private static ByteArray byteArray(byte[] bytes) {
        return proxy(ByteArray.class, (p, method, args) -> {
            if (method.getName().equals("getBytes")) return bytes.clone();
            throw new UnsupportedOperationException(method.getName());
        });
    }

    private static HttpRequest request(RequestState state) {
        return request(state, new ArrayList<>());
    }

    private static HttpRequest request(RequestState state, List<String> calls) {
        return proxy(HttpRequest.class, (p, method, args) -> switch (method.getName()) {
            case "isInScope" -> true;
            case "httpService" -> proxy(burp.api.montoya.http.HttpService.class, (service, m, a) -> switch (m.getName()) {
                case "host" -> "example.test";
                case "port" -> 443;
                case "secure" -> true;
                default -> throw new UnsupportedOperationException(m.getName());
            });
            case "method" -> state.method();
            case "path" -> state.path();
            case "httpVersion" -> state.version();
            case "bodyToString" -> state.body();
            case "headers" -> state.headers();
            case "headerValue" -> state.headers().stream()
                    .filter(header -> header.name().equalsIgnoreCase((String) args[0]))
                    .map(HttpHeader::value)
                    .findFirst().orElse(null);
            case "withMethod" -> request(state.withMethod((String) args[0]), calls);
            case "withPath" -> request(state.withPath((String) args[0]), calls);
            case "withRemovedHeaders" -> {
                List<HttpHeader> gone = castHeaders(args[0]);
                calls.add("remove " + gone);
                yield request(state.withHeaders(state.headers().stream().filter(h -> !gone.contains(h)).toList()), calls);
            }
            case "withAddedHeaders" -> {
                calls.add("add " + args[0]);
                yield request(state.withAddedHeaders(castHeaders(args[0])), calls);
            }
            case "withUpdatedHeader" -> {
                calls.add("update " + args[0]);
                yield request(state.withHeaders(state.headers().stream().map(h -> h.name().equalsIgnoreCase((String) args[0])
                        ? header(h.name(), (String) args[1]) : h).toList()), calls);
            }
            case "withBody" -> request(state.withBody((String) args[0]), calls);
            case "toString" -> state.method() + " " + state.path() + " " + state.version();
            case "hashCode" -> System.identityHashCode(p);
            case "equals" -> p == args[0];
            default -> throw new UnsupportedOperationException(method.getName());
        });
    }

    @SuppressWarnings("unchecked")
    private static List<HttpHeader> castHeaders(Object value) {
        return (List<HttpHeader>) value;
    }

    private static HttpHeader header(String name, String value) {
        return proxy(HttpHeader.class, (p, method, args) -> switch (method.getName()) {
            case "name" -> name;
            case "value" -> value;
            case "toString" -> name + ": " + value;
            case "hashCode" -> System.identityHashCode(p);
            case "equals" -> p == args[0];
            default -> throw new UnsupportedOperationException(method.getName());
        });
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, java.lang.reflect.InvocationHandler handler) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler);
    }

    private record RequestState(
            String method, String path, String version, String body, List<HttpHeader> headers) {
        private RequestState withMethod(String value) {
            return new RequestState(value, path, version, body, headers);
        }

        private RequestState withPath(String value) {
            return new RequestState(method, value, version, body, headers);
        }

        private RequestState withHeaders(List<HttpHeader> values) {
            return new RequestState(method, path, version, body, List.copyOf(values));
        }

        private RequestState withAddedHeaders(List<HttpHeader> values) {
            ArrayList<HttpHeader> combined = new ArrayList<>(headers);
            combined.addAll(values);
            return withHeaders(combined);
        }

        private RequestState withBody(String value) {
            ArrayList<HttpHeader> updated = new ArrayList<>(headers);
            updated.removeIf(header -> header.name().equalsIgnoreCase("Content-Length"));
            updated.add(header("Content-Length", Integer.toString(value.length())));
            return new RequestState(method, path, version, value, List.copyOf(updated));
        }
    }
}
