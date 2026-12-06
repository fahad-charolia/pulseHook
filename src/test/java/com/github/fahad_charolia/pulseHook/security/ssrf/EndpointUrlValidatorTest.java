package com.github.fahad_charolia.pulseHook.security.ssrf;

import com.github.fahad_charolia.pulseHook.config.PulseHookProperties;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.util.Map;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

class EndpointUrlValidatorTest {

    // Fake DNS: host name -> IP literal.
    private static final Map<String, String> DNS = Map.of(
            "public.example.com", "93.184.216.34",
            "internal.example.com", "10.1.2.3",
            "rebind.example.com", "127.0.0.1");

    private final PulseHookProperties props = new PulseHookProperties();

    private EndpointUrlValidator validator() {
        Function<String, InetAddress[]> resolver = host -> {
            try {
                String ip = DNS.getOrDefault(host, host.matches("[0-9.]+|[0-9a-f:]+") ? host : null);
                return ip == null ? null : new InetAddress[]{InetAddress.getByName(ip)};
            } catch (Exception e) {
                return null;
            }
        };
        return new EndpointUrlValidator(props, resolver);
    }

    @Test
    void publicHttpsUrl_isAccepted() {
        assertThat(validator().problemWith("https://public.example.com/hook")).isEmpty();
        assertThat(validator().problemWith("http://public.example.com:8080/hook?x=1")).isEmpty();
    }

    @Test
    void privateAndInternalAddresses_areRejected() {
        for (String url : new String[]{
                "http://127.0.0.1/x", "http://localhost/x", "http://10.0.0.5/x", "http://172.16.0.1/x",
                "http://192.168.1.1/x", "http://169.254.169.254/latest/meta-data", "http://0.0.0.0/x",
                "http://100.64.0.1/x", "http://[::1]/x", "http://[fd00::1]/x", "http://internal.example.com/x",
                "http://rebind.example.com/x"}) {
            assertThat(validator().problemWith(url)).as(url).isPresent();
        }
    }

    @Test
    void localhostNameIsRejectedEvenWithoutDnsFake() {
        EndpointUrlValidator real = new EndpointUrlValidator(props);
        assertThat(real.problemWith("http://localhost:9999/x")).isPresent();
    }

    @Test
    void badSchemesAndShapes_areRejected() {
        assertThat(validator().problemWith("ftp://public.example.com/x")).isPresent();
        assertThat(validator().problemWith("file:///etc/passwd")).isPresent();
        assertThat(validator().problemWith("gopher://public.example.com")).isPresent();
        assertThat(validator().problemWith("http://user:pw@public.example.com/x")).hasValueSatisfying(m -> assertThat(m).contains("credentials"));
        assertThat(validator().problemWith("http:///nohost")).isPresent();
        assertThat(validator().problemWith("not a url")).isPresent();
        assertThat(validator().problemWith(null)).isPresent();
    }

    @Test
    void unresolvableHost_isRejected() {
        assertThat(validator().problemWith("http://does-not-exist.example.com/x"))
                .hasValueSatisfying(m -> assertThat(m).contains("resolved"));
    }

    @Test
    void requireHttps_rejectsPlainHttp() {
        props.getSsrf().setRequireHttps(true);
        assertThat(validator().problemWith("http://public.example.com/x")).isPresent();
        assertThat(validator().problemWith("https://public.example.com/x")).isEmpty();
    }

    @Test
    void allowPrivateNetworks_acceptsInternalTargets() {
        props.getSsrf().setAllowPrivateNetworks(true);
        assertThat(validator().problemWith("http://10.0.0.5/x")).isEmpty();
        assertThat(validator().problemWith("http://localhost/x")).isEmpty();
    }

    @Test
    void allowedAndBlockedHosts_overrideTheNetworkCheck() {
        props.getSsrf().getAllowedHosts().add("internal.example.com");
        props.getSsrf().getBlockedHosts().add("public.example.com");
        assertThat(validator().problemWith("http://internal.example.com/x")).isEmpty();
        assertThat(validator().problemWith("http://public.example.com/x")).isPresent();
    }

    @Test
    void disabled_acceptsEverythingThatIsNotNull() {
        props.getSsrf().setEnabled(false);
        assertThat(validator().problemWith("http://169.254.169.254/")).isEmpty();
    }
}
