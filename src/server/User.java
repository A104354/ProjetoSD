package server;

/** Um utilizador registado. */
public class User {
    public final String name;
    public final String password;
    public final Institution institution;   // null para o administrador
    public final boolean admin;

    int used = 0;

    public User(String name, String password, Institution institution, boolean admin) {
        this.name = name;
        this.password = password;
        this.institution = institution;
        this.admin = admin;
    }
}
