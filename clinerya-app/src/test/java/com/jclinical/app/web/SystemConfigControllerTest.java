package com.jclinical.app.web;

import com.jclinical.core.security.PlatformAccessDeniedException;
import com.jclinical.users.domain.model.User;
import com.jclinical.users.infra.security.CurrentUserResolver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SystemConfigControllerTest {

    private final SystemConfigRepository repository = mock(SystemConfigRepository.class);
    private final CurrentUserResolver users = mock(CurrentUserResolver.class);
    private final SystemConfigController controller = new SystemConfigController(repository, users);

    @Test
    void readsAndUpsertsConfigurationAsPlatformAdmin() {
        when(users.getCurrentUser()).thenReturn(admin());
        SystemConfigEntity entity = new SystemConfigEntity("backup_retention_days", "365", "Backups");
        when(repository.findById("backup_retention_days")).thenReturn(Optional.of(entity));
        var found = controller.getConfig("backup_retention_days");
        assertEquals(200, found.getStatusCode().value());
        assertEquals("365", found.getBody().value());

        when(repository.save(entity)).thenReturn(entity);
        var updated = controller.updateConfig("backup_retention_days", new SystemConfigController.UpdateConfigRequest("730", null));
        assertEquals("730", updated.getBody().value());
        assertEquals("Backups", updated.getBody().description());

        when(repository.findById("new_key")).thenReturn(Optional.empty());
        SystemConfigEntity newEntity = new SystemConfigEntity("new_key", "on", "feature toggle");
        when(repository.save(org.mockito.ArgumentMatchers.any(SystemConfigEntity.class))).thenReturn(newEntity);
        var created = controller.updateConfig("new_key", new SystemConfigController.UpdateConfigRequest("on", "feature toggle"));
        assertEquals("new_key", created.getBody().key());
        assertEquals("feature toggle", created.getBody().description());
    }

    @Test
    void returnsNotFoundForMissingConfiguration() {
        when(users.getCurrentUser()).thenReturn(admin());
        when(repository.findById("missing")).thenReturn(Optional.empty());
        assertEquals(404, controller.getConfig("missing").getStatusCode().value());
    }

    @Test
    void deniesNonAdminBeforeAccessingGlobalConfigurationOrBackup() {
        when(users.getCurrentUser()).thenReturn(User.builder().email("staff@example.com").platformAdmin(false).build());
        assertThrows(PlatformAccessDeniedException.class, () -> controller.getConfig("backup_retention_days"));
        assertThrows(PlatformAccessDeniedException.class, () -> controller.triggerBackup(new MockHttpServletResponse()));
        verify(repository, never()).findById("backup_retention_days");
    }

    @Test
    void streamsGzippedBackupFromConfiguredAbsoluteExecutable(@TempDir Path tempDir) throws Exception {
        Path executable = fakePgDump(tempDir);
        ReflectionTestUtils.setField(controller, "dbUrl", "jdbc:postgresql://db.example:5440/clinic_db?ssl=true");
        ReflectionTestUtils.setField(controller, "dbUsername", "backup-user");
        ReflectionTestUtils.setField(controller, "dbPassword", "secret");
        ReflectionTestUtils.setField(controller, "pgDumpPath", executable.toString());
        when(users.getCurrentUser()).thenReturn(admin());
        MockHttpServletResponse response = new MockHttpServletResponse();

        controller.triggerBackup(response);

        assertEquals(200, response.getStatus());
        assertEquals("application/gzip", response.getContentType());
        assertTrue(response.getHeader("Content-Disposition").contains("backup_"));
        try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(response.getContentAsByteArray()))) {
            assertEquals("database-backup", new String(gzip.readAllBytes()));
        }
    }

    @Test
    void reportsInvalidDatabaseUrlAndRejectsRelativeDumpPath() throws Exception {
        when(users.getCurrentUser()).thenReturn(admin());
        MockHttpServletResponse invalidUrl = new MockHttpServletResponse();
        ReflectionTestUtils.setField(controller, "dbUrl", "jdbc:postgresql://database-without-name");
        controller.triggerBackup(invalidUrl);
        assertEquals(500, invalidUrl.getStatus());
        assertEquals("application/json;charset=UTF-8", invalidUrl.getContentType());

        MockHttpServletResponse relativeExecutable = new MockHttpServletResponse();
        ReflectionTestUtils.setField(controller, "dbUrl", "jdbc:postgresql://localhost/clinic");
        ReflectionTestUtils.setField(controller, "pgDumpPath", "pg_dump");
        controller.triggerBackup(relativeExecutable);
        assertEquals(500, relativeExecutable.getStatus());
        assertEquals("application/json;charset=UTF-8", relativeExecutable.getContentType());
    }

    @Test
    void reportsMissingExecutableWithoutLeakingCredentials(@TempDir Path tempDir) throws Exception {
        when(users.getCurrentUser()).thenReturn(admin());
        ReflectionTestUtils.setField(controller, "dbUrl", "jdbc:postgresql://localhost/clinic");
        ReflectionTestUtils.setField(controller, "dbUsername", "backup-user");
        ReflectionTestUtils.setField(controller, "dbPassword", "never-return-this");
        ReflectionTestUtils.setField(controller, "pgDumpPath", tempDir.resolve("missing-pg-dump").toString());
        MockHttpServletResponse response = new MockHttpServletResponse();
        controller.triggerBackup(response);
        assertEquals(500, response.getStatus());
        assertTrue(response.getContentAsString().contains("No se pudo ejecutar pg_dump"));
        assertTrue(!response.getContentAsString().contains("never-return-this"));
    }

    /** Ejecutable de prueba que escribe el respaldo en la salida estándar, en Linux y en Windows. */
    private static Path fakePgDump(Path directory) throws Exception {
        boolean windows = System.getProperty("os.name").startsWith("Windows");
        Path executable = directory.resolve(windows ? "pg_dump.cmd" : "pg_dump");
        Files.writeString(executable, windows
                ? "@echo off\r\n<nul set /p \"=database-backup\"\r\nexit /b 0\r\n"
                : "#!/bin/sh\nprintf 'database-backup'\n");
        executable.toFile().setExecutable(true);
        return executable;
    }

    private static User admin() {
        return User.builder().id(UUID.randomUUID()).email("admin@example.com").platformAdmin(true).build();
    }
}
