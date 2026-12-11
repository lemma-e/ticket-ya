import com.ticketya.http.HttpClientFactory;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpResponse;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class HttpClientFactoryTest {

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void trazaPublicaNoAgregaClaveInterna(boolean conTraza) throws Exception {
        HttpRequest request = mock(HttpRequest.class);
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-TicketYa-Internal", "synthetic-caller-header");
        when(request.getHeaders()).thenReturn(headers);

        ClientHttpRequestExecution execution = mock(ClientHttpRequestExecution.class);
        ClientHttpResponse response = mock(ClientHttpResponse.class);
        byte[] body = new byte[0];
        when(execution.execute(request, body)).thenReturn(response);

        MDC.remove("traceId");
        if (conTraza) {
            MDC.put("traceId", "trace-prueba");
        }

        try {
            assertSame(response, HttpClientFactory.traceInterceptor()
                    .intercept(request, body, execution));

            assertEquals(conTraza ? "trace-prueba" : null,
                    headers.getFirst("X-Trace-Id"));
            assertNull(headers.getFirst("X-TicketYa-Internal"));
            verify(execution).execute(request, body);
        } finally {
            MDC.remove("traceId");
        }
    }
}
