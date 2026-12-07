import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.jdbc.datasource.init.ScriptException;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Savepoint;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.*;

/** Requiere una base PostgreSQL descartable y vacia. Nunca usa la base de la aplicacion. */
class ImportesMigracionIT {
    private Connection conectar() throws Exception {
        String puerto = System.getProperty("ticketya.money-test.port", "5437");
        Connection conn = DriverManager.getConnection(
                "jdbc:postgresql://127.0.0.1:" + puerto + "/ticketya_money_test",
                "postgres", "ticketya-money-test");
        conn.setAutoCommit(false);
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT current_database()")) {
            assertTrue(rs.next());
            assertEquals("ticketya_money_test", rs.getString(1));
        }
        return conn;
    }

    private void crearTablas(Connection conn) throws Exception {
        try (Statement sentencia = conn.createStatement()) {
            sentencia.execute("CREATE TABLE public.compra (id BIGINT PRIMARY KEY, total DOUBLE PRECISION)");
            sentencia.execute("CREATE TABLE public.ticket (id BIGINT PRIMARY KEY, precio DOUBLE PRECISION)");
        }
    }

    private void migrar(Connection conn) throws Exception {
        ResourceDatabasePopulator migracion = new ResourceDatabasePopulator(
                new ClassPathResource("db/migrations/006_importes_decimales.sql"));
        migracion.setSeparator(ScriptUtils.EOF_STATEMENT_SEPARATOR);
        migracion.populate(conn);
    }

    @Test
    void unaBaseNuevaNoRequiereTablasPrevias() throws Exception {
        try (Connection conn = conectar()) {
            try {
                migrar(conn);
                assertFalse(existeTabla(conn, "compra"));
                assertFalse(existeTabla(conn, "ticket"));
            } finally {
                conn.rollback();
            }
        }
    }

    @Test
    void conservaCentavosNulosYEsIdempotente() throws Exception {
        try (Connection conn = conectar()) {
            try {
                crearTablas(conn);
                try (Statement sentencia = conn.createStatement()) {
                    sentencia.executeUpdate("INSERT INTO public.compra VALUES (1, 19.99), (2, NULL)");
                    sentencia.executeUpdate("INSERT INTO public.ticket VALUES (1, 0.10), (2, NULL)");
                }

                migrar(conn);
                migrar(conn);

                verificarTipo(conn, "compra", "total", "numeric", 19, 2);
                assertEquals(new BigDecimal("19.99"), importe(conn, "compra", "total", 1));
                assertNull(importe(conn, "compra", "total", 2));
                verificarTipo(conn, "ticket", "precio", "numeric", 19, 2);
                assertEquals(new BigDecimal("0.10"), importe(conn, "ticket", "precio", 1));
                assertNull(importe(conn, "ticket", "precio", 2));
                BigDecimal exacto = new BigDecimal("99999999999999.99");
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO public.compra (id, total) VALUES (3, ?)")) {
                    ps.setBigDecimal(1, exacto);
                    ps.executeUpdate();
                }
                assertEquals(exacto, importe(conn, "compra", "total", 3));
            } finally {
                conn.rollback();
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"1.005", "NaN", "Infinity", "1e17"})
    void importeIncompatibleAbortaSinAlterarLasColumnas(String valor) throws Exception {
        try (Connection conn = conectar()) {
            try {
                crearTablas(conn);
                try (Statement sentencia = conn.createStatement()) {
                    sentencia.executeUpdate("INSERT INTO public.compra VALUES (1, 19.99)");
                }
                try (PreparedStatement ps = conn.prepareStatement("INSERT INTO public.ticket VALUES (1, CAST(? AS DOUBLE PRECISION))")) {
                    ps.setString(1, valor);
                    ps.executeUpdate();
                }

                Savepoint antes = conn.setSavepoint();
                ScriptException error = assertThrows(ScriptException.class, () -> migrar(conn));
                Throwable causa = error;
                while (causa.getCause() != null) causa = causa.getCause();
                assertTrue(causa.getMessage().contains("Importes incompatibles"));
                conn.rollback(antes);

                verificarTipo(conn, "compra", "total", "double precision", null, null);
                verificarTipo(conn, "ticket", "precio", "double precision", null, null);
                assertEquals(0, new BigDecimal("19.99").compareTo(importe(conn, "compra", "total", 1)));
                try (Statement st = conn.createStatement();
                     ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM public.ticket")) {
                    assertTrue(rs.next());
                    assertEquals(1L, rs.getLong(1));
                }
            } finally {
                conn.rollback();
            }
        }
    }

    private boolean existeTabla(Connection conn, String tabla) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT 1 FROM information_schema.tables WHERE table_schema='public' AND table_name=?")) {
            ps.setString(1, tabla);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private void verificarTipo(Connection conn, String tabla, String columna,
                               String tipo, Integer precision, Integer escala) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT data_type, numeric_precision, numeric_scale FROM information_schema.columns "
                        + "WHERE table_schema='public' AND table_name=? AND column_name=?")) {
            ps.setString(1, tabla);
            ps.setString(2, columna);
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals(tipo, rs.getString(1));
                if (precision != null) assertEquals(precision.intValue(), rs.getInt(2));
                if (escala != null) assertEquals(escala.intValue(), rs.getInt(3));
            }
        }
    }

    private BigDecimal importe(Connection conn, String tabla, String columna, long id) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT " + columna + " FROM public." + tabla + " WHERE id=?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                return rs.getBigDecimal(1);
            }
        }
    }
}
