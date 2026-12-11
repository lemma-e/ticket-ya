package com.microserviciolugar.security;

import com.ticketya.security.InternalLink;
import java.util.Collections;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;


@Component("internoAuth")
public class InternoAuth {
    @Value("${ticketya.internal.ticket-lugar.key:}") private String claveInterna;

    public boolean esInterna() {
        var attrs = RequestContextHolder.getRequestAttributes();
        if (!(attrs instanceof ServletRequestAttributes servlet)) return false;
        var request = servlet.getRequest();
        return "DELETE".equals(request.getMethod())
                && InternalLink.TICKET_LUGAR.authenticates(claveInterna,
                        Collections.list(request.getHeaders(InternalLink.HEADER)),
                        request.getMethod(), request.getRequestURI());
    }
}
