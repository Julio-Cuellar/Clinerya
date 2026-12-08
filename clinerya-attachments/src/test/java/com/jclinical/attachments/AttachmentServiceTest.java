package com.jclinical.attachments;

import com.jclinical.core.plan.ClinicPlanCode;
import com.jclinical.core.plan.PlanLimitExceededException;
import com.jclinical.core.plan.PlanLimitType;
import com.jclinical.core.plan.PlanSnapshot;
import com.jclinical.core.plan.PlanStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Regresion: el tipo de archivo se validaba con el Content-Type de la peticion, que lo
 * elige quien sube el archivo. Bastaba con declarar "image/png" para almacenar cualquier
 * cosa —un HTML o un ejecutable— dentro del expediente.
 */
class AttachmentServiceTest {

    private static final byte[] PNG_HEADER =
            {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};

    private AttachmentService service;
    private SpringDataAttachmentRepository repository;
    private final UUID clinicId = UUID.randomUUID();
    private final UUID patientId = UUID.randomUUID();
    private static final long GIB = 1024L * 1024L * 1024L;
    private ClinicPlanCode planCode = ClinicPlanCode.MAX;
    private long extraStorage = 0L;
    private boolean hasPlan = true;

    @BeforeEach
    void setUp(@TempDir Path tempDir) {
        repository = mock(SpringDataAttachmentRepository.class);
        when(repository.save(any(AttachmentEntity.class))).thenAnswer(call -> call.getArgument(0));
        service = new AttachmentService(repository, id -> hasPlan
                ? Optional.of(new PlanSnapshot(planCode, PlanStatus.ACTIVE, 0, extraStorage))
                : Optional.empty());
        ReflectionTestUtils.setField(service, "uploadDirectory", tempDir.toString());
    }

    private MockMultipartFile file(String declaredContentType, byte[] content) {
        return new MockMultipartFile("file", "estudio.png", declaredContentType, content);
    }

    @Test
    void storageUploadIsAllowedUpToTheExactPlanLimit() {
        planCode = ClinicPlanCode.PLUS;
        when(repository.sumSizeBytesByClinicId(clinicId)).thenReturn(10 * GIB - PNG_HEADER.length);

        AttachmentEntity saved = service.store(clinicId, patientId, "elemento", file("image/png", PNG_HEADER));

        assertEquals("image/png", saved.getContentType());
    }

    @Test
    void storageUploadAboveThePlanLimitIsRejectedAndNothingIsWritten(@TempDir Path tempDir) throws IOException {
        planCode = ClinicPlanCode.PLUS;
        ReflectionTestUtils.setField(service, "uploadDirectory", tempDir.toString());
        when(repository.sumSizeBytesByClinicId(clinicId)).thenReturn(10 * GIB - PNG_HEADER.length + 1);

        PlanLimitExceededException ex = assertThrows(PlanLimitExceededException.class,
                () -> service.store(clinicId, patientId, "elemento", file("image/png", PNG_HEADER)));

        assertEquals(PlanLimitType.STORAGE, ex.limitType());
        assertEquals(10 * GIB, ex.limit());
        verify(repository, org.mockito.Mockito.never()).save(any(AttachmentEntity.class));
        try (var files = Files.list(tempDir)) {
            assertEquals(0, files.count());
        }
    }

    @Test
    void extraStorageRaisesTheLimit() {
        planCode = ClinicPlanCode.PLUS;
        extraStorage = 20 * GIB;
        when(repository.sumSizeBytesByClinicId(clinicId)).thenReturn(25 * GIB);

        service.store(clinicId, patientId, "elemento", file("image/png", PNG_HEADER));
    }

    @Test
    void cappedPlansLockTheClinicBeforeMeasuringUsageSoParallelUploadsCannotOvershoot() {
        planCode = ClinicPlanCode.PRO;
        when(repository.sumSizeBytesByClinicId(clinicId)).thenReturn(0L);

        service.store(clinicId, patientId, "elemento", file("image/png", PNG_HEADER));

        var order = org.mockito.Mockito.inOrder(repository);
        order.verify(repository).lockClinicStorage(AttachmentService.storageLockKey(clinicId));
        order.verify(repository).sumSizeBytesByClinicId(clinicId);
        order.verify(repository).save(any(AttachmentEntity.class));
    }

    /** Max ya no es ilimitado (CLINYA-39): incluye 500 GiB y se mide como cualquier plan con tope. */
    @Test
    void maxPlanLocksTheClinicAndMeasuresUsageLikeAnyCappedPlan() {
        when(repository.sumSizeBytesByClinicId(clinicId)).thenReturn(0L);

        service.store(clinicId, patientId, "elemento", file("image/png", PNG_HEADER));

        var order = org.mockito.Mockito.inOrder(repository);
        order.verify(repository).lockClinicStorage(AttachmentService.storageLockKey(clinicId));
        order.verify(repository).sumSizeBytesByClinicId(clinicId);
        order.verify(repository).save(any(AttachmentEntity.class));
    }

    @Test
    void maxPlanAllowsUploadsUpToItsFiveHundredGibAndRejectsOneByteMore() {
        when(repository.sumSizeBytesByClinicId(clinicId)).thenReturn(500 * GIB - PNG_HEADER.length);
        service.store(clinicId, patientId, "elemento", file("image/png", PNG_HEADER));

        when(repository.sumSizeBytesByClinicId(clinicId)).thenReturn(500 * GIB - PNG_HEADER.length + 1);
        PlanLimitExceededException ex = assertThrows(PlanLimitExceededException.class,
                () -> service.store(clinicId, patientId, "elemento", file("image/png", PNG_HEADER)));

        assertEquals(PlanLimitType.STORAGE, ex.limitType());
        assertEquals(500 * GIB, ex.limit());
        verify(repository, org.mockito.Mockito.times(1)).save(any(AttachmentEntity.class));
    }

    @Test
    void aClinicWithoutPlanCannotUploadFiles() {
        hasPlan = false;
        when(repository.sumSizeBytesByClinicId(clinicId)).thenReturn(0L);

        assertThrows(PlanLimitExceededException.class,
                () -> service.store(clinicId, patientId, "elemento", file("image/png", PNG_HEADER)));
    }

    @Test
    void rejectsHtmlDisguisedAsPng() {
        byte[] html = "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8);

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> service.store(clinicId, patientId, "elemento", file("image/png", html)));

        assertEquals("Tipo de archivo no permitido. Solo se aceptan PDF, JPG y PNG.", error.getMessage());
    }

    @Test
    void acceptsARealPngEvenWithAWrongDeclaredContentType() throws IOException {
        // El contenido manda: el Content-Type declarado es irrelevante en ambos sentidos.
        AttachmentEntity saved = service.store(
                clinicId, patientId, "elemento", file("application/octet-stream", PNG_HEADER));

        assertEquals("image/png", saved.getContentType());
    }

    @Test
    void storesTheDetectedTypeNotTheDeclaredOne() {
        byte[] pdf = "%PDF-1.7\n...".getBytes(StandardCharsets.US_ASCII);

        AttachmentEntity saved = service.store(clinicId, patientId, "elemento", file("image/jpeg", pdf));

        assertEquals("application/pdf", saved.getContentType());
    }

    @Test
    void rejectsEmptyFiles() {
        assertThrows(IllegalArgumentException.class,
                () -> service.store(clinicId, patientId, "elemento", file("image/png", new byte[0])));
    }

    @Test
    void rejectsContentTooShortToIdentify() {
        assertThrows(IllegalArgumentException.class,
                () -> service.store(clinicId, patientId, "elemento", file("image/png", new byte[]{0x01, 0x02})));
    }

    @Test
    void acceptsJpegAndFallsBackWhenOriginalFilenameIsMissing() throws IOException {
        byte[] jpeg = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x01};
        MultipartFile image = mock(MultipartFile.class);
        when(image.isEmpty()).thenReturn(false);
        when(image.getSize()).thenReturn((long) jpeg.length);
        when(image.getBytes()).thenReturn(jpeg);
        when(image.getOriginalFilename()).thenReturn(null);

        AttachmentEntity saved = service.store(clinicId, patientId, "elemento", image);

        assertEquals("image/jpeg", saved.getContentType());
        assertEquals("archivo", saved.getOriginalFilename());
        assertEquals(".jpg", Path.of(saved.getStoredPath()).getFileName().toString().substring(36));
    }

    @Test
    void rejectsFilesOverMaximumSizeBeforeReadingContent() {
        MockMultipartFile oversized = new MockMultipartFile(
                "file", "large.pdf", "application/pdf", new byte[10 * 1024 * 1024 + 1]);

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> service.store(clinicId, patientId, "elemento", oversized));

        assertEquals("El archivo excede el tamaño máximo permitido (10 MB).", error.getMessage());
    }

    @Test
    void listsReadsAndDeletesStoredAttachments() throws IOException {
        byte[] pdf = "%PDF-1.7\ncontenido".getBytes(StandardCharsets.US_ASCII);
        AttachmentEntity saved = service.store(clinicId, patientId, "consulta", file("application/pdf", pdf));
        when(repository.findByIdAndPatientId(saved.getId(), patientId)).thenReturn(Optional.of(saved));
        when(repository.findByPatientIdAndClinicIdAndElementIdOrderByCreatedAtAsc(patientId, clinicId, "consulta"))
                .thenReturn(List.of(saved));

        assertEquals(List.of(saved), service.listByPatientClinicAndElement(patientId, clinicId, "consulta"));
        assertEquals(saved, service.get(saved.getId(), patientId));
        assertEquals("%PDF-1.7\ncontenido", new String(service.readContent(saved), StandardCharsets.US_ASCII));
        service.delete(saved.getId(), patientId);

        assertEquals(false, Files.exists(Path.of(saved.getStoredPath())));
        verify(repository).delete(saved);
    }

    @Test
    void reportsMissingAttachmentsAndUnreadableStoredContent() throws IOException {
        UUID missingId = UUID.randomUUID();
        when(repository.findByIdAndPatientId(missingId, patientId)).thenReturn(Optional.empty());
        assertThrows(IllegalArgumentException.class, () -> service.get(missingId, patientId));

        Path absentFile = Path.of("missing", "attachment.pdf");
        AttachmentEntity missingContent = AttachmentEntity.builder().storedPath(absentFile.toString()).build();
        assertThrows(java.io.UncheckedIOException.class, () -> service.readContent(missingContent));
    }
}
