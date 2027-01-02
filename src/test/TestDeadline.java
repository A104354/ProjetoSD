package test;

/** Evita que uma regressão deixe a JVM de teste bloqueada nas threads do servidor. */
final class TestDeadline {
    static void start(int seconds, String name) {
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            error.printStackTrace();
            System.exit(1);
        });
        Thread timer = new Thread(() -> {
            try { Thread.sleep(seconds * 1000L); }
            catch (InterruptedException e) { return; }
            System.err.println("FALHOU: timeout global em " + name + " (" + seconds + " s)");
            System.exit(1);
        }, "test-deadline");
        timer.setDaemon(true);
        timer.start();
    }
}
