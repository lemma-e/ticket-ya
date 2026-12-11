import com.ticketya.http.HttpClientFactory;
import com.ticketya.security.InternalLink;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class InternalCredentialPropagationRedTest {
    // Synthetic credential scoped to Ticket -> Lugar. All RED assertions retained.
    private static final String KEY = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String LUGAR = "http://localhost:8083";
    private static final String HEADER = "X-TicketYa-Internal";

    private RestTemplate client() {
        return HttpClientFactory.restTemplate(Map.of(InternalLink.TICKET_LUGAR,
                new HttpClientFactory.Destination(LUGAR, KEY)), 2000, 5000, 0, 0, 3, 10000);
    }

    @Test
    void publicListingMustNotCarrySecret() {
        check(LUGAR + "/lugares", HttpMethod.GET, null);
    }

    @Test
    void publicSearchMustNotCarrySecret() {
        check(LUGAR + "/lugares/buscarPorCiudad?ciudad=Tandil", HttpMethod.GET, null);
    }

    @Test
    void unknownDestinationMustNotCarrySecret() {
        check("http://untrusted.invalid:8083/lugares/interno/sectores/11/precio",
                HttpMethod.GET, null);
    }

    @Test
    void unapprovedMethodMustNotCarrySecret() {
        check(LUGAR + "/lugares/interno/sectores/11/precio", HttpMethod.POST, null);
    }

    @Test
    void approvedPrivateRequestKeepsCredentialAndTrace() {
        check(LUGAR + "/lugares/interno/sectores/11/precio", HttpMethod.GET, KEY);
    }

    private void check(String uri, HttpMethod method, String expectedKey) {
        RestTemplate client = client();
        MockRestServiceServer server = MockRestServiceServer.bindTo(client).build();
        server.expect(requestTo(uri)).andExpect(method(method))
                .andExpect(request -> {
                    assertEquals("s0311-synthetic-trace", request.getHeaders().getFirst("X-Trace-Id"));
                    assertEquals(expectedKey, request.getHeaders().getFirst(HEADER),
                            "S03-11: scoped outbound credential");
                })
                .andRespond(withSuccess("ok", MediaType.TEXT_PLAIN));
        MDC.put("traceId", "s0311-synthetic-trace");
        try {
            assertEquals("ok", client.exchange(uri, method, HttpEntity.EMPTY, String.class).getBody());
            server.verify();
        } finally {
            MDC.remove("traceId");
        }
    }
}
