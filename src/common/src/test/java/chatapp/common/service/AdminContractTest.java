package chatapp.common.service;

import chatapp.common.dto.admin.AdminProfile;
import chatapp.common.net.Anonymous;
import chatapp.common.net.Wire;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectOutputStream;
import java.util.Arrays;
import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AdminContractTest {

    @Test
    void profileSurvivesTheWireFilter() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ObjectOutputStream out = new ObjectOutputStream(bytes);
        Wire.write(out, new AdminProfile(1, "admin", "Admin"));
        try (var in = Wire.input(new ByteArrayInputStream(bytes.toByteArray()))) {
            assertEquals(new AdminProfile(1, "admin", "Admin"), in.readObject());
        }
    }

    @Test
    void onlySignInIsAnonymousAndNoMethodIsOverloaded() throws Exception {
        var methods = AdminService.class.getMethods();
        assertEquals(methods.length, new HashSet<>(Arrays.stream(methods).map(m -> m.getName()).toList()).size());
        assertTrue(AdminService.class.getMethod("signIn", String.class, String.class)
                .isAnnotationPresent(Anonymous.class));
        assertFalse(AdminService.class.getMethod("signOut").isAnnotationPresent(Anonymous.class));
    }
}
