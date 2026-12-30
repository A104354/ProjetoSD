package common;

public final class Protocol {
    private Protocol() {}
    public static final int REGISTER = 1, LOGIN = 2, SUBMIT_TASK = 3,
        GET_TASKS = 4, GET_TOKENS = 5, ADMIN_LOGIN = 6, ADD_AGENT = 7,
        REMOVE_AGENT = 8, RESET_CLIENT_WINDOW = 9, RESET_INSTITUTION_WINDOW = 10,
        GET_SYSTEM_STATE = 11;
    public static final int SUCCESS = 100, ERROR = 101, TASK_RESULT = 102,
        TASK_BLOCKED = 103, TASK_RESUMED = 104, TASKS_STATE = 105,
        TOKENS_STATE = 106, SYSTEM_STATE = 107;
    public static final int MAX_PAYLOAD = 16 * 1024 * 1024;
    public static boolean isRequest(int type) { return type >= REGISTER && type <= GET_SYSTEM_STATE; }
    public static boolean isNotification(int type) { return type == TASK_BLOCKED || type == TASK_RESUMED; }
    public static boolean isResponse(int type) {
        return type >= SUCCESS && type <= SYSTEM_STATE && !isNotification(type);
    }
}
