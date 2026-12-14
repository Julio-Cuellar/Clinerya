package com.jclinical.app.payments;

import com.jclinical.core.security.StaffPermission;
import com.jclinical.core.security.StaffPermissionCheckerPort;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DigitalPaymentsPermissionAdapterTest {
    @Test
    void delegatesViewAndManageToTheirAccountingPermissions() {
        StaffPermissionCheckerPort staff = mock(StaffPermissionCheckerPort.class);
        UUID clinic = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        when(staff.hasPermission(clinic, user, StaffPermission.VIEW_ACCOUNTING)).thenReturn(true);
        when(staff.hasPermission(clinic, user, StaffPermission.MANAGE_ACCOUNTING)).thenReturn(false);
        DigitalPaymentsPermissionAdapter adapter = new DigitalPaymentsPermissionAdapter(staff);

        assertTrue(adapter.canView(user, clinic));
        assertFalse(adapter.canManage(user, clinic));
        assertFalse(adapter.canView(null, clinic));
        assertFalse(adapter.canManage(user, null));
        verify(staff).hasPermission(clinic, user, StaffPermission.VIEW_ACCOUNTING);
        verify(staff).hasPermission(clinic, user, StaffPermission.MANAGE_ACCOUNTING);
    }
}
