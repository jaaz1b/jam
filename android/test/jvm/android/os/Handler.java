package android.os;

import java.util.Iterator;
import java.util.concurrent.DelayQueue;
import java.util.concurrent.Delayed;
import java.util.concurrent.TimeUnit;

/** Stand-in for tests without Android: one thread, tasks in the order of their time. */
public class Handler {
    private static final class Task implements Delayed {
        final Runnable run;
        final long at;
        Task(Runnable run, long at) { this.run = run; this.at = at; }
        @Override public long getDelay(TimeUnit unit) { return unit.convert(at - SystemClock.elapsedRealtime(), TimeUnit.MILLISECONDS); }
        @Override public int compareTo(Delayed other) { return Long.compare(at, ((Task) other).at); }
    }

    private final DelayQueue<Task> tasks = new DelayQueue<>();

    public Handler(Looper looper) {
        Thread thread = new Thread(() -> {
            while (true) {
                Task task = tasks.poll();
                try {
                    if (task == null) Thread.sleep(5);
                    else task.run.run();
                } catch (InterruptedException e) {
                    return;
                } catch (Throwable e) {
                    e.printStackTrace(System.out);
                    System.exit(3);
                }
            }
        });
        thread.setDaemon(true);
        thread.start();
    }

    public boolean post(Runnable run) { return postDelayed(run, 0); }
    public boolean postDelayed(Runnable run, long ms) { return tasks.add(new Task(run, SystemClock.elapsedRealtime() + ms)); }
    public void removeCallbacks(Runnable run) {
        for (Iterator<Task> all = tasks.iterator(); all.hasNext(); ) if (all.next().run == run) all.remove();
    }
}
