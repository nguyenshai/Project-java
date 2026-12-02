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
    void usersDtosSurviveTheWireFilterAndTheFormHidesItsPassword() throws Exception {
        var detail = new chatapp.common.dto.admin.UserDetail(5, "Ann Lee", "annlee", "ann@example.com", null,
                java.time.LocalDate.of(2003, 1, 2), "Female", chatapp.common.enums.AccountStatus.LOCKED,
                java.time.LocalDateTime.of(2026, 3, 4, 5, 6));
        var list = new java.util.ArrayList<>(java.util.List.of(detail));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ObjectOutputStream out = new ObjectOutputStream(bytes);
        Wire.write(out, list);
        try (var in = Wire.input(new ByteArrayInputStream(bytes.toByteArray()))) {
            assertEquals(list, in.readObject());
        }
        var form = new chatapp.common.dto.admin.UserForm("A", "annlee", "a@b.co", null, null, "Male", "s3cretpw");
        assertFalse(form.toString().contains("s3cretpw"));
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
