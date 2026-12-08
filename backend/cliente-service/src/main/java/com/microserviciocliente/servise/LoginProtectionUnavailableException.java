package com.microserviciocliente.servise;

public class LoginProtectionUnavailableException extends RuntimeException {
    public LoginProtectionUnavailableException() {
        super("Inicio de sesion temporalmente no disponible");
    }
}
