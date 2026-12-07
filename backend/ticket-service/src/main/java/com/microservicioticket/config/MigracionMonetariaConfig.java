package com.microservicioticket.config;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.autoconfigure.orm.jpa.EntityManagerFactoryDependsOnPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import javax.sql.DataSource;

@Configuration(proxyBeanMethods = false)
public class MigracionMonetariaConfig {
    // Hibernate update no debe convertir ni redondear columnas historicas por su cuenta.
    @Bean
    static EntityManagerFactoryDependsOnPostProcessor migrarAntesDeJpa() {
        return new EntityManagerFactoryDependsOnPostProcessor("migracionMonetaria");
    }

    @Bean
    InitializingBean migracionMonetaria(DataSource dataSource) {
        return () -> {
            ResourceDatabasePopulator migracion = new ResourceDatabasePopulator(
                    new ClassPathResource("db/migrations/006_importes_decimales.sql"));
            // El bloque DO contiene varios comandos y es una unica sentencia SQL.
            migracion.setSeparator(ScriptUtils.EOF_STATEMENT_SEPARATOR);
            migracion.execute(dataSource);
        };
    }
}
