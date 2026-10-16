package com.intuit.tank.httpclient5;

import java.net.URI;
import java.net.URL;

import com.intuit.tank.http.AuthCredentials;
import com.intuit.tank.http.AuthScheme;
import com.intuit.tank.http.BaseRequest;
import com.intuit.tank.http.BaseResponse;
import com.intuit.tank.http.TankCookie;
import com.intuit.tank.http.TankHttpClient;
import com.intuit.tank.test.TestGroups;
import org.apache.hc.core5.http.ContentType;
import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.*;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;

import static com.github.tomakehurst.wiremock.client.WireMock.*;

public class TankHttpClient5Test {

    private WireMockServer wireMockServer;

    @BeforeEach
    public void setup() {
        wireMockServer = new WireMockServer(WireMockConfiguration.options().dynamicPort()
                .withRootDirectory("src/test/resources"));
        wireMockServer.start();
        wireMockServer.resetAll();
        configureFor("localhost", wireMockServer.port());
    }

    @AfterEach
    public void teardown() {
        wireMockServer.stop();
    }

    @Test
    @Tag(TestGroups.FUNCTIONAL)
    public void addBasicAuth() {

        BaseRequest request = getRequest(new TankHttpClient5(), wireMockServer.baseUrl() + "/basic-auth/test/test_pass");
        request.getHttpclient().addAuth(AuthCredentials.builder().withUserName("test").withPassword("test_pass").withRealm("bogus").withScheme(AuthScheme.Basic).build());
        request.addHeader("X-Test-Mode", "Fail");

        request.doGet(null);
        BaseResponse response = request.getResponse();
        assertNotNull(response);
        assertEquals(401, response.getHttpCode());


        request = getRequest(new TankHttpClient5(), wireMockServer.baseUrl() + "/basic-auth/test/test_pass");
        request.getHttpclient().addAuth(AuthCredentials.builder().withUserName("test").withPassword("test_pass").withRealm("Fake Realm").withScheme(AuthScheme.Basic).build());
        request.addHeader("X-Test-Mode", "Pass");

        request.doGet(null);
        response = request.getResponse();
        assertNotNull(response);
        assertEquals(200, response.getHttpCode());
        assertNotNull(response.getBody());

    }

    @Test
    @Tag(TestGroups.FUNCTIONAL)
    public void addDigestAuth() {
        BaseRequest request = getRequest(new TankHttpClient5(), wireMockServer.baseUrl() + "/digest-auth/auth/test/test_pass");
        request.getHttpclient().addAuth(AuthCredentials.builder().withUserName("test").withPassword("test_pass").withScheme(AuthScheme.Basic).build());
        request.addHeader("X-Test-Mode", "Fail");

        request.doGet(null);
        BaseResponse response = request.getResponse();
        assertNotNull(response);
        assertEquals(401, response.getHttpCode());

        request = getRequest(new TankHttpClient5(), wireMockServer.baseUrl() + "/digest-auth/auth/test/test_pass");
        request.getHttpclient().addAuth(AuthCredentials.builder().withUserName("test").withPassword("test_pass").withScheme(AuthScheme.Digest).build());
        request.addHeader("X-Test-Mode", "Pass");

        request.doGet(null);
        response = request.getResponse();
        assertNotNull(response);
        assertEquals(200, response.getHttpCode());
        assertNotNull(response.getBody());

    }

    @Test
    @Tag(TestGroups.FUNCTIONAL)
    public void doDelete() {
        BaseRequest request = getRequest(new TankHttpClient5(), wireMockServer.baseUrl() + "/delete");
        request.doDelete(null);
        BaseResponse response = request.getResponse();
        assertNotNull(response);
        assertEquals(200, response.getHttpCode());
    }

    @Test
    @Tag(TestGroups.FUNCTIONAL)
    public void doGet() {
        BaseRequest request = getRequest(new TankHttpClient5(), wireMockServer.baseUrl() + "/get");
        request.doGet(null);
        BaseResponse response = request.getResponse();
        assertNotNull(response);
        assertEquals(200, response.getHttpCode());
        assertNotNull(response.getBody());
    }

    @Test
    @Tag(TestGroups.FUNCTIONAL)
    public void doPost() {
        BaseRequest request = getRequest(new TankHttpClient5(), wireMockServer.baseUrl() + "/post");
        request.setBody("{\"title\":\"Direct deposit with Credit Karma Money™ checking account¹\"}");
        request.setContentType(ContentType.APPLICATION_JSON.getMimeType());
        request.doPost(null);
        BaseResponse response = request.getResponse();
        verify(exactly(1), postRequestedFor(urlEqualTo("/post"))
                .withHeader("Content-Type", equalTo("application/json"))
                .withRequestBody(containing("Money™")));
        assertNotNull(response);
        assertEquals(200, response.getHttpCode());
        assertNotNull(response.getBody());
    }

    @Test
    @Tag(TestGroups.FUNCTIONAL)
    public void doPut() {
        BaseRequest request = getRequest(new TankHttpClient5(), wireMockServer.baseUrl() + "/put");
        request.setBody("{\"title\":\"Direct deposit with Credit Karma Money™ checking account¹\"}");
        request.setContentType(ContentType.APPLICATION_JSON.getMimeType());
        request.doPut(null);
        BaseResponse response = request.getResponse();
        verify(exactly(1), putRequestedFor(urlEqualTo("/put"))
                .withHeader("Content-Type", equalTo("application/json"))
                .withRequestBody(containing("Money™")));
        assertNotNull(response);
        assertEquals(200, response.getHttpCode());
    }

    @Test
    @Tag(TestGroups.FUNCTIONAL)
    public void doPatch() {
        wireMockServer.stubFor(patch(urlEqualTo("/patch"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{}"))
        );

        BaseRequest request = getRequest(new TankHttpClient5(), wireMockServer.baseUrl() + "/patch");
        request.setBody("{\"title\":\"Direct deposit with Credit Karma Money™ checking account¹\"}");
        request.setContentType(ContentType.APPLICATION_JSON.getMimeType());
        request.doPatch(null);
        BaseResponse response = request.getResponse();
        verify(exactly(1), patchRequestedFor(urlEqualTo("/patch"))
                .withHeader("Content-Type", equalTo("application/json"))
                .withRequestBody(containing("Money™")));
        assertNotNull(response);
        assertEquals(200, response.getHttpCode());
    }

    @Test
    @Tag(TestGroups.FUNCTIONAL)
    public void clearSession() {
        wireMockServer.stubFor(get(urlEqualTo("/cookies"))
                .withCookie("test-cookie", matching(".*"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"cookies\": {\"test-cookie\": \"test-value\"}}"))
                .atPriority(1)
        );

        wireMockServer.stubFor(get(urlEqualTo("/cookies"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"cookies\": {}}"))
                .atPriority(2)
        );

        BaseRequest request = getRequest(new TankHttpClient5(), wireMockServer.baseUrl() + "/cookies");
        request.getHttpclient().setCookie(TankCookie.builder().withName("test-cookie").withValue("test-value").withDomain("localhost").withPath("/").build());
        request.doGet(null);
        BaseResponse response = request.getResponse();
        assertNotNull(response);
        assertEquals(200, response.getHttpCode());
        assertEquals("test-value", response.getCookies().get("test-cookie"));
        request.getHttpclient().clearSession();

        request.doGet(null);
        response = request.getResponse();
        assertNotNull(response);
        assertEquals(200, response.getHttpCode());
        assertTrue(response.getCookies().isEmpty());
    }

    @Test
    @Tag(TestGroups.FUNCTIONAL)
    public void setCookie() {
        wireMockServer.stubFor(get(urlEqualTo("/cookies"))
                .withCookie("test-cookie", matching(".*"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"cookies\": {\"test-cookie\": \"test-value\"}}"))
                .atPriority(1)
        );

        BaseRequest request = getRequest(new TankHttpClient5(), wireMockServer.baseUrl() + "/cookies");
        request.getHttpclient().setCookie(TankCookie.builder().withName("test-cookie").withValue("test-value").withDomain("localhost").withPath("/").build());
        request.doGet(null);
        BaseResponse response = request.getResponse();
        assertNotNull(response);
        assertEquals(200, response.getHttpCode());
        assertEquals("test-value", response.getCookies().get("test-cookie"));
    }

    @Test
    @Tag(TestGroups.FUNCTIONAL)
    public void testBrotliEncoding() {
        // Pre-compressed brotli data for "Hello, Brotli!"
        byte[] brotliCompressed = java.util.Base64.getDecoder().decode("jwaASGVsbG8sIEJyb3RsaSED");
        String expectedText = "Hello, Brotli!";
        
        wireMockServer.stubFor(get(urlEqualTo("/brotli"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Encoding", "br")
                        .withHeader("Content-Type", "text/plain")
                        .withBody(brotliCompressed))
        );

        BaseRequest request = getRequest(new TankHttpClient5(), wireMockServer.baseUrl() + "/brotli");
        request.doGet(null);
        BaseResponse response = request.getResponse();
        assertNotNull(response);
        assertEquals(200, response.getHttpCode());
        assertEquals("br", response.getHttpHeader("Content-Encoding"));
        // Verify the body is properly decoded
        assertNotNull(response.getBody());
        assertEquals(expectedText, response.getBody());
    }

    @Test
    @Tag(TestGroups.FUNCTIONAL)
    public void testGzipEncoding() throws java.io.IOException {
        String expectedText = "Hello, GZIP!";
        java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
        try (java.util.zip.GZIPOutputStream gzos = new java.util.zip.GZIPOutputStream(baos)) {
            gzos.write(expectedText.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        byte[] gzipCompressed = baos.toByteArray();

        wireMockServer.stubFor(get(urlEqualTo("/gzip"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Encoding", "gzip")
                        .withHeader("Content-Type", "text/plain")
                        .withBody(gzipCompressed))
        );

        BaseRequest request = getRequest(new TankHttpClient5(), wireMockServer.baseUrl() + "/gzip");
        request.doGet(null);
        BaseResponse response = request.getResponse();
        assertNotNull(response);
        assertEquals(200, response.getHttpCode());
        assertNotNull(response.getBody());
        assertEquals(expectedText, response.getBody());
    }

    @Test
    @Tag(TestGroups.FUNCTIONAL)
    public void testEmptyResponseWithContentEncoding() {
        wireMockServer.stubFor(get(urlEqualTo("/empty-br"))
                .willReturn(aResponse()
                        .withStatus(202)
                        .withHeader("Content-Encoding", "br")
                        .withHeader("Content-Type", "text/plain")
                        .withBody(new byte[0]))
        );

        BaseRequest request = getRequest(new TankHttpClient5(), wireMockServer.baseUrl() + "/empty-br");
        assertDoesNotThrow(() -> request.doGet(null));
        BaseResponse response = request.getResponse();
        assertNotNull(response);
        assertEquals(202, response.getHttpCode());
    }

    @Test
    @Tag(TestGroups.FUNCTIONAL)
    public void testUnknownContentEncoding() {
        wireMockServer.stubFor(get(urlEqualTo("/unknown-encoding"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Encoding", "unknown-encoding")
                        .withHeader("Content-Type", "text/plain")
                        .withBody("raw data"))
        );

        // HttpClient 5 rejects content encodings it has no decoder for
        BaseRequest request = getRequest(new TankHttpClient5(), wireMockServer.baseUrl() + "/unknown-encoding");
        assertThrows(RuntimeException.class, () -> request.doGet(null));
    }

    @Test
    @Tag(TestGroups.FUNCTIONAL)
    public void testNoContentEncoding() {
        wireMockServer.stubFor(get(urlEqualTo("/plain"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "text/plain")
                        .withBody("plain text"))
        );

        BaseRequest request = getRequest(new TankHttpClient5(), wireMockServer.baseUrl() + "/plain");
        request.doGet(null);
        BaseResponse response = request.getResponse();
        assertNotNull(response);
        assertEquals(200, response.getHttpCode());
        assertEquals("plain text", response.getBody());
    }

    @Test
    @Tag(TestGroups.FUNCTIONAL)
    public void keepsAllRepeatedResponseHeaders() {
        wireMockServer.stubFor(post(urlEqualTo("/init"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Set-Cookie", "first=1; Path=/")
                        .withHeader("Set-Cookie", "second=2; Path=/")
                        .withHeader("Set-Cookie", "third=3; Path=/"))
        );

        BaseRequest request = getRequest(new TankHttpClient3(), wireMockServer.baseUrl() + "/init");
        request.doPost(null);
        BaseResponse response = request.getResponse();

        assertEquals("first=1; Path=/,second=2; Path=/,third=3; Path=/", response.getHttpHeader("Set-Cookie"));
        assertEquals("1", response.getCookies().get("first"));
        assertEquals("2", response.getCookies().get("second"));
        assertEquals("3", response.getCookies().get("third"));
    }

    @Test
    @Disabled
    @Tag(TestGroups.FUNCTIONAL)
    public void setProxy() {
        BaseRequest request = getRequest(new TankHttpClient5(), "http://httpbin.org/ip/");
        request.getHttpclient().setProxy("168.9.128.152", 8080);
        request.doGet(null);
        BaseResponse response = request.getResponse();
        assertNotNull(response);
        assertEquals(200, response.getHttpCode());
        String body = response.getBody();

        request.doGet(null);
        response = request.getResponse();
        assertNotNull(response);
        assertEquals(200, response.getHttpCode());
        assertEquals(body, response.getBody());

        // unset proxy
        request.getHttpclient().setProxy(null, -1);
        request.doGet(null);
        response = request.getResponse();
        assertNotNull(response);
        assertEquals(200, response.getHttpCode());
        assertNotEquals(body, response.getBody());
    }

    @Test
    @Tag(TestGroups.MANUAL)
    public void testSSL() {
//        System.setProperty("jsse.enableSNIExtension", "false");
        BaseRequest request = getRequest(new TankHttpClient5(), "https://turbotax.intuit.com/");
        request.doGet(null);
        BaseResponse response = request.getResponse();
        assertNotNull(response);
//        assertEquals(403, response.getHttpCode());

    }

    private BaseRequest getRequest(TankHttpClient client, String url) {
        try {
            URL u = URI.create(url).toURL();
            client.setHttpClient(null);
            BaseRequest request = new MockBaseRequest(client);
            request.setHost(u.getHost());
            request.setPath(u.getPath());
            request.setProtocol(u.getProtocol());
            request.setPort(u.getPort());
            return request;
        } catch (Exception e) {
            e.printStackTrace();
            throw new RuntimeException(e);
        }
    }
}

