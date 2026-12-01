public final class Smoke {
    public static void main(String[] args) throws InterruptedException {
        Thread first = new Thread(() -> System.out.println("Worker 0"));
        Thread second = new Thread(() -> System.out.println("Worker 1"));
        first.start();
        second.start();
        first.join();
        second.join();
        System.out.println("Main: both workers joined");
    }
}
