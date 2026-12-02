package chatapp.common.dto.admin;

import java.io.Serializable;
import java.time.LocalDate;

/**
 * What the administrator types when adding or editing a user. {@code password} is used only when adding.
 * {@code address} and {@code birthDate} are optional; {@code gender} is Male, Female or Other.
 */
public record UserForm(String fullName, String username, String email, String address, LocalDate birthDate,
                       String gender, String password) implements Serializable {
    private static final long serialVersionUID = 1L;

    @Override
    public String toString() { // never print the password
        return "UserForm[username=" + username + "]";
    }
}
