package com.jclinical.users.infra.adapters.in.web;

import com.jclinical.core.security.TooManyLoginAttemptsException;
import org.junit.jupiter.api.Test;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class GlobalExceptionHandlerTest {

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new ExceptionTriggerController())
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();

    @Test
    void jsonIlegibleDevuelve400ConElFormatoDeErrorDeLaApi() throws Exception {
        mvc.perform(post("/errores/json").contentType(MediaType.APPLICATION_JSON).content("{"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("Bad Request"))
                .andExpect(jsonPath("$.message").isNotEmpty());
    }

    @Test
    void parametroDeTipoInvalidoDevuelve400ConElFormatoDeErrorDeLaApi() throws Exception {
        mvc.perform(get("/errores/uuid/no-es-un-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("Bad Request"))
                .andExpect(jsonPath("$.message").isNotEmpty());
    }

    // Hallado al probar con la aplicacion real: una ruta inexistente respondia 500 en vez de 404.
    @Test
    void rutaInexistenteDevuelve404ConElFormatoDeErrorDeLaApi() throws Exception {
        mvc.perform(get("/errores/no-recurso"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.error").value("Not Found"))
                .andExpect(jsonPath("$.message").isNotEmpty());
    }

    @Test
    void parametroRequeridoAusenteDevuelve400ConElFormatoDeErrorDeLaApi() throws Exception {
        mvc.perform(get("/errores/parametro"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("Bad Request"))
                .andExpect(jsonPath("$.message").isNotEmpty());
    }

    @Test
    void metodoNoSoportadoDevuelve405ConElFormatoDeErrorDeLaApi() throws Exception {
        mvc.perform(get("/errores/metodo"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.status").value(405))
                .andExpect(jsonPath("$.error").value("Method Not Allowed"))
                .andExpect(jsonPath("$.message").isNotEmpty());
    }

    @Test
    void valorQueExcedeLaLongitudDevuelve400SinFiltrarDetallesDeSql() throws Exception {
        mvc.perform(post("/errores/integridad/longitud"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("Bad Request"))
                .andExpect(jsonPath("$.message").isNotEmpty())
                .andExpect(jsonPath("$.message", not(containsString("private_table"))))
                .andExpect(jsonPath("$.message", not(containsString("22001"))));
    }

    @Test
    void claveUnicaDuplicadaDevuelve409SinFiltrarDetallesDeSql() throws Exception {
        mvc.perform(post("/errores/integridad/unicidad"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("Conflict"))
                .andExpect(jsonPath("$.message").isNotEmpty())
                .andExpect(jsonPath("$.message", not(containsString("private_table"))))
                .andExpect(jsonPath("$.message", not(containsString("23505"))));
    }

    @Test
    void codigoInternoDeMaterialDuplicadoDevuelve409ConMensajeClaro() throws Exception {
        mvc.perform(post("/errores/integridad/codigo-material"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.message").value(
                        "Ya existe un material con el mismo código interno en esta clínica."));
    }

    @Test
    void pacienteConHistorialDevuelve400ConMensajeClaro() throws Exception {
        mvc.perform(post("/errores/paciente-con-historial"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").value(
                        "No se puede eliminar un paciente con citas, notas clínicas o cobros registrados."));
    }

    @Test
    void subidaQueExcedeElLimiteDevuelve413ConElFormatoDeErrorDeLaApi() throws Exception {
        mvc.perform(post("/errores/subida-grande"))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.status").value(413))
                .andExpect(jsonPath("$.error").value("Payload Too Large"))
                .andExpect(jsonPath("$.message")
                        .value("El archivo excede el tamaño permitido (máximo 10 MB)."));
    }

    @Test
    void referenciaForaneaInvalidaDevuelve409SinFiltrarDetallesDeSql() throws Exception {
        mvc.perform(post("/errores/integridad/foranea"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("Conflict"))
                .andExpect(jsonPath("$.message").isNotEmpty())
                .andExpect(jsonPath("$.message", not(containsString("private_table"))))
                .andExpect(jsonPath("$.message", not(containsString("23503"))));
    }

    // CLINYA-97: demasiados intentos fallidos de login para una cuenta.
    @Test
    void demasiadosIntentosDeLoginDevuelve429ConElFormatoDeErrorDeLaApi() throws Exception {
        mvc.perform(post("/errores/login-limitado"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.error").value("Too Many Requests"))
                .andExpect(jsonPath("$.message").value("Demasiados intentos. Intenta de nuevo en unos minutos."));
    }

    @RestController
    @RequestMapping("/errores")
    static class ExceptionTriggerController {

        @PostMapping("/json")
        Map<String, Object> json(@RequestBody Map<String, Object> body) {
            return body;
        }

        @GetMapping("/no-recurso")
        String noRecurso() throws NoResourceFoundException {
            throw new NoResourceFoundException(HttpMethod.GET, "/no-existe");
        }

        @GetMapping("/uuid/{id}")
        UUID uuid(@PathVariable UUID id) {
            return id;
        }

        @GetMapping("/parametro")
        String parametro(@RequestParam("requerido") String requerido) {
            return requerido;
        }

        @PostMapping("/metodo")
        String metodo() {
            return "ok";
        }

        @PostMapping("/login-limitado")
        void loginLimitado() {
            throw new TooManyLoginAttemptsException();
        }

        @PostMapping("/integridad/longitud")
        void longitud() {
            throw violation("22001");
        }

        @PostMapping("/integridad/unicidad")
        void unicidad() {
            throw violation("23505");
        }

        @PostMapping("/integridad/foranea")
        void foranea() {
            throw violation("23503");
        }

        @PostMapping("/integridad/codigo-material")
        void codigoMaterialDuplicado() {
            SQLException sqlException = new SQLException("private details", "23505");
            throw new DataIntegrityViolationException("private details", new ConstraintViolationException(
                    "private details", sqlException, "ux_materials_clinic_internal_code_normalized"));
        }

        @PostMapping("/paciente-con-historial")
        void pacienteConHistorial() {
            throw new IllegalStateException(
                    "No se puede eliminar un paciente con citas, notas clínicas o cobros registrados.");
        }

        @PostMapping("/subida-grande")
        void subidaGrande() {
            throw new MaxUploadSizeExceededException(10L * 1024 * 1024);
        }

        private static DataIntegrityViolationException violation(String sqlState) {
            return new DataIntegrityViolationException("detalle de private_table", new SQLException(
                    "detalle de private_table", sqlState));
        }
    }
}
