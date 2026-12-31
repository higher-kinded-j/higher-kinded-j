// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.fasterxml.jackson.annotation.JsonCreator;
import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.http.HttpClient.Redirect;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.impl.classic.HttpClientBuilder;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.util.Timeout;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.client.JettyClientHttpRequestFactory;
import org.springframework.http.client.ReactorClientHttpRequestFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import reactor.netty.http.client.HttpClient;
import reactor.netty.resources.ConnectionProvider;

/**
 * {@link HkjHttpClients#neverSent} on what each of Spring's request factories throws, for each way
 * a POST can fail, from a server on the loopback address that counts the requests it reads.
 *
 * <p>No failure after a server read the request may be selected: that repeats an order. The two
 * exceptions pinned here are why the caller must turn off redirects and a client's own retries.
 */
@DisplayName("HkjHttpClients.neverSent on each request factory")
class NeverSentTest {

  private static final Duration CONNECT_TIMEOUT = Duration.ofMillis(500);

  /** Long enough for HttpClient 5 to wait a second and send again after a 503. */
  private static final Duration READ_TIMEOUT = Duration.ofSeconds(20);

  private static final Duration SHORT = Duration.ofMillis(400);

  private static final String OK = "HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n";

  /** How a test departs from the factory's usual setting: one that follows redirects. */
  private enum Option {
    /** Give up soon on an answer, and on a wait for a pooled connection. */
    SHORT_WAITS,
    ONE_CONNECTION,
    NO_REDIRECTS,
    NO_RETRIES_OF_ITS_OWN
  }

  private enum Factory {
    JDK {
      @Override
      ClientHttpRequestFactory create(Set<Option> options) {
        JdkClientHttpRequestFactory factory =
            new JdkClientHttpRequestFactory(
                java.net.http.HttpClient.newBuilder()
                    .connectTimeout(CONNECT_TIMEOUT)
                    .followRedirects(follows(options) ? Redirect.NORMAL : Redirect.NEVER)
                    .build());
        factory.setReadTimeout(readTimeout(options));
        return factory;
      }
    },
    SIMPLE {
      @Override
      ClientHttpRequestFactory create(Set<Option> options) {
        // It follows a redirect of a GET alone
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(CONNECT_TIMEOUT);
        factory.setReadTimeout(readTimeout(options));
        return factory;
      }
    },
    JETTY {
      @Override
      ClientHttpRequestFactory create(Set<Option> options) {
        org.eclipse.jetty.client.HttpClient client = new org.eclipse.jetty.client.HttpClient();
        client.setConnectTimeout(CONNECT_TIMEOUT.toMillis());
        client.setFollowRedirects(follows(options));
        if (options.contains(Option.ONE_CONNECTION)) {
          client.setMaxConnectionsPerDestination(1);
        }
        JettyClientHttpRequestFactory factory = new JettyClientHttpRequestFactory(client);
        factory.setReadTimeout(readTimeout(options));
        return factory;
      }
    },
    REACTOR_NETTY {
      @Override
      ClientHttpRequestFactory create(Set<Option> options) {
        HttpClient client =
            options.contains(Option.ONE_CONNECTION)
                ? HttpClient.create(
                    ConnectionProvider.builder("one")
                        .maxConnections(1)
                        .pendingAcquireTimeout(SHORT)
                        .build())
                : HttpClient.create();
        ReactorClientHttpRequestFactory factory =
            new ReactorClientHttpRequestFactory(client.followRedirect(follows(options)));
        factory.setConnectTimeout(CONNECT_TIMEOUT);
        // Its wait for a connection has a timeout of its own, above
        factory.setReadTimeout(
            options.contains(Option.ONE_CONNECTION) ? READ_TIMEOUT : readTimeout(options));
        return factory;
      }
    },
    HTTP_CLIENT_5 {
      @Override
      ClientHttpRequestFactory create(Set<Option> options) {
        PoolingHttpClientConnectionManagerBuilder connections =
            PoolingHttpClientConnectionManagerBuilder.create()
                .setDefaultConnectionConfig(
                    ConnectionConfig.custom()
                        .setConnectTimeout(Timeout.of(CONNECT_TIMEOUT))
                        .build());
        if (options.contains(Option.ONE_CONNECTION)) {
          connections.setMaxConnTotal(1);
        }
        HttpClientBuilder client = HttpClients.custom().setConnectionManager(connections.build());
        if (!follows(options)) {
          client.disableRedirectHandling();
        }
        if (options.contains(Option.NO_RETRIES_OF_ITS_OWN)) {
          client.disableAutomaticRetries();
        }
        HttpComponentsClientHttpRequestFactory factory =
            new HttpComponentsClientHttpRequestFactory(client.build());
        factory.setConnectionRequestTimeout(SHORT);
        factory.setReadTimeout(
            options.contains(Option.ONE_CONNECTION) ? READ_TIMEOUT : readTimeout(options));
        return factory;
      }
    };

    abstract ClientHttpRequestFactory create(Set<Option> options);

    private static boolean follows(Set<Option> options) {
      return !options.contains(Option.NO_REDIRECTS);
    }

    private static Duration readTimeout(Set<Option> options) {
      return options.contains(Option.SHORT_WAITS) ? SHORT : READ_TIMEOUT;
    }
  }

  /** What a server does once it has read a request, the first being number 1. */
  @FunctionalInterface
  private interface Answer {
    void give(Server server, Socket connection, int request) throws Exception;
  }

  /** A server on the loopback address that counts the requests it reads. */
  private static final class Server implements AutoCloseable {

    private final ServerSocket socket;
    private final Answer answer;
    private final AtomicInteger read = new AtomicInteger();
    private final CountDownLatch firstRead = new CountDownLatch(1);
    private final CountDownLatch closed = new CountDownLatch(1);

    Server(ServerSocket socket, Answer answer) {
      this.socket = socket;
      this.answer = answer;
      Thread.ofVirtual().start(this::accept);
    }

    String url(String scheme) {
      return scheme + "://127.0.0.1:" + socket.getLocalPort() + "/orders";
    }

    private void accept() {
      try {
        while (true) {
          Socket connection = socket.accept();
          Thread.ofVirtual().start(() -> serve(connection));
        }
      } catch (IOException stopped) {
        // The test, or the answer, stopped the server
      }
    }

    private void serve(Socket connection) {
      try (connection) {
        InputStream in = new BufferedInputStream(connection.getInputStream());
        while (!connection.isClosed()) {
          String head = head(in);
          // An order the test never lets the server finish reading is announced by its type
          if (!head.contains("application/octet-stream")) {
            in.skipNBytes(contentLength(head));
          }
          int request = read.incrementAndGet();
          firstRead.countDown();
          answer.give(this, connection, request);
        }
      } catch (Exception ended) {
        // The client has gone, or the TLS handshake failed
      }
    }

    private static String head(InputStream in) throws IOException {
      StringBuilder head = new StringBuilder();
      while (head.indexOf("\r\n\r\n") < 0) {
        int next = in.read();
        if (next < 0) {
          throw new EOFException();
        }
        head.append((char) next);
      }
      return head.toString().toLowerCase(Locale.ROOT);
    }

    private static int contentLength(String head) {
      int name = head.indexOf("content-length:");
      return name < 0
          ? 0
          : Integer.parseInt(head.substring(name + 15, head.indexOf("\r\n", name)).trim());
    }

    /** Refuses every connection from now on, as a server that restarts does. */
    void stopListening() throws IOException {
      socket.close();
    }

    @Override
    public void close() throws IOException {
      closed.countDown();
      socket.close();
    }
  }

  private static void send(Socket connection, String response) throws IOException {
    connection.getOutputStream().write(response.getBytes(StandardCharsets.US_ASCII));
    connection.getOutputStream().flush();
  }

  private static void reset(Socket connection) throws IOException {
    connection.setSoLinger(true, 0);
    connection.close();
  }

  private final Deque<AutoCloseable> opened = new ArrayDeque<>();

  @AfterEach
  void closeAll() throws Exception {
    while (!opened.isEmpty()) {
      opened.pop().close();
    }
  }

  private <T extends AutoCloseable> T open(T resource) {
    opened.push(resource);
    return resource;
  }

  /** The address the tests' URLs name, whichever family the platform prefers. */
  private static InetAddress loopback() throws IOException {
    return InetAddress.getByAddress(new byte[] {127, 0, 0, 1});
  }

  private static ServerSocket listening() throws IOException {
    return new ServerSocket(0, 50, loopback());
  }

  private Server server(Answer answer) throws IOException {
    return open(new Server(listening(), answer));
  }

  /** A port that refuses every connection: it is taken, and nothing listens on it. */
  private String refusingUrl() throws IOException {
    Socket taken = open(new Socket());
    taken.bind(new InetSocketAddress(loopback(), 0));
    return "http://127.0.0.1:" + taken.getLocalPort() + "/orders";
  }

  private RestClient client(Factory factory, Option... options) {
    ClientHttpRequestFactory created = factory.create(Set.of(options));
    if (created instanceof DisposableBean disposable) {
      open(disposable::destroy);
    }
    return RestClient.builder().requestFactory(created).build();
  }

  private static ResponseEntity<Void> post(RestClient client, String url) {
    return client
        .post()
        .uri(url)
        .contentType(MediaType.APPLICATION_JSON)
        .body("{\"item\":1}")
        .retrieve()
        .toBodilessEntity();
  }

  private static Throwable failureOf(RestClient client, String url) {
    Throwable failure = catchThrowable(() -> post(client, url));
    assertThat(failure).as("the POST fails").isNotNull();
    return failure;
  }

  @Nested
  @DisplayName("The request never left")
  class NeverLeft {

    @ParameterizedTest
    @EnumSource
    @DisplayName("a refused connection is selected")
    void refused(Factory factory) throws Exception {
      Throwable failure = failureOf(client(factory), refusingUrl());

      assertThat(HkjHttpClients.neverSent(failure)).as("%s", failure).isTrue();
    }

    @ParameterizedTest
    @EnumSource
    @DisplayName("a host that does not resolve is selected")
    void unknownHost(Factory factory) {
      // RFC 6761 keeps .invalid from ever resolving
      Throwable failure = failureOf(client(factory), "http://orders.invalid/orders");

      assertThat(HkjHttpClients.neverSent(failure)).as("%s", failure).isTrue();
    }

    @ParameterizedTest
    @CsvSource({
      "JDK, true",
      "REACTOR_NETTY, true",
      "HTTP_CLIENT_5, true",
      // The JDK's SocketTimeoutException, which the simple factory's read timeout is too
      "SIMPLE, false",
      "JETTY, false"
    })
    @DisplayName("a connect timeout is selected where its class says it is one")
    void connectTimeout(Factory factory, boolean selected) throws Exception {
      Throwable failure = failureOf(client(factory), urlThatNeverConnects());

      assertThat(HkjHttpClients.neverSent(failure)).as("%s", failure).isEqualTo(selected);
    }

    /** A port whose queue of connections waiting to be accepted is full. */
    private String urlThatNeverConnects() throws IOException {
      ServerSocket full = open(new ServerSocket(0, 1, loopback()));
      boolean connects = true;
      for (int waiting = 0; connects && waiting < 10; waiting++) {
        Socket socket = open(new Socket());
        try {
          socket.connect(full.getLocalSocketAddress(), 300);
        } catch (SocketTimeoutException dropped) {
          connects = false;
        } catch (IOException refused) {
          break;
        }
      }
      assumeTrue(!connects, "this platform does not leave a connection waiting");
      return "http://127.0.0.1:" + full.getLocalPort() + "/orders";
    }

    // The JDK's client and HttpURLConnection put no limit on connections, so nothing waits for one
    @ParameterizedTest
    @CsvSource({
      "REACTOR_NETTY, true",
      "HTTP_CLIENT_5, true",
      // Its whole exchange's timeout, which its read timeout is too
      "JETTY, false"
    })
    @DisplayName("a wait for a pooled connection is selected where its class says it is one")
    void noPooledConnection(Factory factory, boolean selected) throws Exception {
      Server server = server((self, _, _) -> self.closed.await());
      RestClient client = client(factory, Option.ONE_CONNECTION, Option.SHORT_WAITS);
      Thread.ofVirtual().start(() -> catchThrowable(() -> post(client, server.url("http"))));
      server.firstRead.await();

      Throwable failure = failureOf(client, server.url("http"));

      assertThat(HkjHttpClients.neverSent(failure)).as("%s", failure).isEqualTo(selected);
    }

    @ParameterizedTest
    @EnumSource
    @DisplayName("a certificate the client does not trust is not selected, as it fails every time")
    void untrustedCertificate(Factory factory, @TempDir Path directory) throws Exception {
      Server server =
          open(new Server(listeningForTls(directory), (_, connection, _) -> send(connection, OK)));

      Throwable failure = failureOf(client(factory), server.url("https"));

      assertThat(HkjHttpClients.neverSent(failure)).as("%s", failure).isFalse();
      assertThat(server.read).hasValue(0);
    }

    private static ServerSocket listeningForTls(Path directory) throws Exception {
      Path store = directory.resolve("server.p12");
      String password = "changeit";
      Process keytool =
          new ProcessBuilder(
                  Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                  "-genkeypair",
                  "-alias",
                  "server",
                  "-keyalg",
                  "EC",
                  "-dname",
                  "CN=localhost",
                  "-storetype",
                  "PKCS12",
                  "-keystore",
                  store.toString(),
                  "-storepass",
                  password)
              .redirectErrorStream(true)
              .redirectOutput(directory.resolve("keytool.log").toFile())
              .start();
      assertThat(keytool.waitFor()).as("keytool's exit status").isZero();
      KeyStore keys = KeyStore.getInstance("PKCS12");
      try (InputStream in = Files.newInputStream(store)) {
        keys.load(in, password.toCharArray());
      }
      KeyManagerFactory managers =
          KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
      managers.init(keys, password.toCharArray());
      SSLContext context = SSLContext.getInstance("TLS");
      context.init(managers.getKeyManagers(), null, null);
      return context.getServerSocketFactory().createServerSocket(0, 50, loopback());
    }

    @ParameterizedTest
    @EnumSource
    @DisplayName("a server that speaks no TLS is not selected, as it fails every time")
    void plainTextServer(Factory factory) throws Exception {
      ServerSocket plain = open(listening());
      Thread.ofVirtual()
          .start(
              () -> {
                try (Socket connection = plain.accept()) {
                  // The client's hello, answered as a server that expects a request line does
                  connection.getInputStream().read(new byte[4096]);
                  send(connection, "HTTP/1.1 400 Bad Request\r\nContent-Length: 0\r\n\r\n");
                } catch (IOException gone) {
                  // The client has gone
                }
              });

      Throwable failure =
          failureOf(client(factory), "https://127.0.0.1:" + plain.getLocalPort() + "/orders");

      assertThat(HkjHttpClients.neverSent(failure)).as("%s", failure).isFalse();
    }

    @ParameterizedTest
    @EnumSource
    @DisplayName("a pooled connection the server had closed is replaced, or not selected")
    void staleConnection(Factory factory) throws Exception {
      Server server =
          server(
              (_, connection, request) -> {
                send(connection, OK);
                if (request == 1) {
                  connection.close();
                }
              });
      RestClient client = client(factory);
      post(client, server.url("http"));

      Throwable failure = catchThrowable(() -> post(client, server.url("http")));

      // HttpClient 5 fails as it does when a server reads the request and closes the connection
      assertThat(failure == null || !HkjHttpClients.neverSent(failure)).as("%s", failure).isTrue();
    }
  }

  /** Reading one resolves its host, so an answer that names an unknown one cannot be decoded. */
  record Printer(InetAddress address) {

    @JsonCreator
    static Printer of(String host) throws UnknownHostException {
      return new Printer(InetAddress.getByName(host));
    }
  }

  @Nested
  @DisplayName("A server read the request, so its failure is not selected")
  class ReadByAServer {

    @ParameterizedTest
    @EnumSource
    @DisplayName("an answer that names a host that does not resolve, so decoding it fails")
    void undecodableAnswer(Factory factory) throws Exception {
      String answer =
          "HTTP/1.1 201 Created\r\nContent-Type: application/json\r\nContent-Length: 17\r\n\r\n"
              + "\"printer.invalid\"";
      Server server = server((_, connection, _) -> send(connection, answer));
      RestClient client = client(factory);

      Throwable failure =
          catchThrowable(
              () ->
                  client.post().uri(server.url("http")).body("{}").retrieve().body(Printer.class));

      assertThat(failure).hasRootCauseInstanceOf(UnknownHostException.class);
      assertThat(HkjHttpClients.neverSent(failure)).as("%s", failure).isFalse();
      assertThat(server.read).hasValue(1);
    }

    private void assertReadOnceAndNotSelected(Server server, RestClient client) {
      Throwable failure = failureOf(client, server.url("http"));

      assertThat(HkjHttpClients.neverSent(failure)).as("%s", failure).isFalse();
      assertThat(server.read).hasValue(1);
    }

    @ParameterizedTest
    @EnumSource
    @DisplayName("a read timeout")
    void readTimeout(Factory factory) throws Exception {
      assertReadOnceAndNotSelected(
          server((self, _, _) -> self.closed.await()), client(factory, Option.SHORT_WAITS));
    }

    @ParameterizedTest
    @EnumSource
    @DisplayName("a connection the server resets, and then refuses, as one that restarts does")
    void reset(Factory factory) throws Exception {
      assertReadOnceAndNotSelected(
          server(
              (self, connection, _) -> {
                self.stopListening();
                NeverSentTest.reset(connection);
              }),
          client(factory));
    }

    @ParameterizedTest
    @EnumSource
    @DisplayName("a connection the server closes with no response, and then refuses")
    void closed(Factory factory) throws Exception {
      assertReadOnceAndNotSelected(
          server(
              (self, connection, _) -> {
                self.stopListening();
                connection.close();
              }),
          client(factory));
    }

    @ParameterizedTest
    @EnumSource
    @DisplayName("a connection the server resets part-way through the request")
    void resetPartWay(Factory factory) throws Exception {
      Server server = server((_, connection, _) -> NeverSentTest.reset(connection));
      RestClient client = client(factory);

      Throwable failure =
          catchThrowable(
              () ->
                  client
                      .post()
                      .uri(server.url("http"))
                      .contentType(MediaType.APPLICATION_OCTET_STREAM)
                      .body(new byte[8_000_000])
                      .retrieve()
                      .toBodilessEntity());

      assertThat(failure).isNotNull();
      assertThat(HkjHttpClients.neverSent(failure)).as("%s", failure).isFalse();
      assertThat(server.read).hasValue(1);
    }

    @ParameterizedTest
    @EnumSource
    @DisplayName("a pooled connection the server resets once it has read the second request")
    void pooledReset(Factory factory) throws Exception {
      Server server =
          server(
              (self, connection, request) -> {
                if (request == 1) {
                  send(connection, OK);
                } else {
                  self.stopListening();
                  NeverSentTest.reset(connection);
                }
              });
      RestClient client = client(factory);
      post(client, server.url("http"));

      Throwable failure = failureOf(client, server.url("http"));

      assertThat(HkjHttpClients.neverSent(failure)).as("%s", failure).isFalse();
      assertThat(server.read).hasValue(2);
    }
  }

  /** What the Javadoc of {@code withRetry} asks of the client, and why. */
  @Nested
  @DisplayName("A client that sends a second request inside one call")
  class SecondRequest {

    /**
     * Pauses first, as Jetty aborts a request redirected before it has noted the last byte sent.
     */
    private Server redirecting(int status) throws IOException {
      String response =
          "HTTP/1.1 %d Moved\r\nContent-Length: 0\r\nLocation: %s\r\n\r\n"
              .formatted(status, refusingUrl());
      return server(
          (_, connection, _) -> {
            Thread.sleep(200);
            send(connection, response);
          });
    }

    // Jetty follows no 307 that has a body, and HttpURLConnection follows no redirect of a POST
    @ParameterizedTest
    @CsvSource({
      "307, JDK",
      "307, REACTOR_NETTY",
      "307, HTTP_CLIENT_5",
      "303, JDK",
      "303, JETTY",
      "303, REACTOR_NETTY",
      "303, HTTP_CLIENT_5"
    })
    @DisplayName("is selected after a redirect to a server that refuses, though the first read it")
    void followedRedirect(int status, Factory factory) throws Exception {
      Server server = redirecting(status);

      Throwable failure = failureOf(client(factory), server.url("http"));

      assertThat(HkjHttpClients.neverSent(failure)).as("%s", failure).isTrue();
      assertThat(server.read).hasValue(1);
    }

    @ParameterizedTest
    @EnumSource
    @DisplayName("answers with the redirect where it follows none")
    void unfollowedRedirect(Factory factory) throws Exception {
      for (int status : new int[] {303, 307}) {
        ResponseEntity<Void> response =
            post(client(factory, Option.NO_REDIRECTS), redirecting(status).url("http"));

        assertThat(response.getStatusCode().value()).isEqualTo(status);
      }
    }

    private Server unavailableThenGone() throws IOException {
      return server(
          (self, connection, _) -> {
            self.stopListening();
            send(
                connection,
                "HTTP/1.1 503 Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
            connection.close();
          });
    }

    @Test
    @DisplayName("is selected after HttpClient 5 retries a 503 itself, though a server read it")
    void ownRetryAfterA503() throws Exception {
      Server server = unavailableThenGone();

      Throwable failure = failureOf(client(Factory.HTTP_CLIENT_5), server.url("http"));

      assertThat(HkjHttpClients.neverSent(failure)).as("%s", failure).isTrue();
      assertThat(server.read).hasValue(1);
    }

    @ParameterizedTest
    @EnumSource
    @DisplayName("is not selected after a 503 where the client does not retry by itself")
    void noRetryAfterA503(Factory factory) throws Exception {
      Server server = unavailableThenGone();

      Throwable failure =
          failureOf(client(factory, Option.NO_RETRIES_OF_ITS_OWN), server.url("http"));

      assertThat(HkjHttpClients.neverSent(failure)).as("%s", failure).isFalse();
      assertThat(server.read).hasValue(1);
    }
  }
}
