package android.os;

import java.util.ArrayList;
import java.util.List;

/** Virtual main looper. Tasks due at the same time run in posting order. */
public final class Handler {
    private static final class Task {
        final long at;
        final Runnable run;

        Task(long at, Runnable run) {
            this.at = at;
            this.run = run;
        }
    }

    private static final List<Task> queue = new ArrayList<>();
    private static long now;

    public boolean post(Runnable run) { return postDelayed(run, 0); }

    public boolean postDelayed(Runnable run, long delay) {
        Task task = new Task(now + delay, run);
        int i = 0;
        while (i < queue.size() && queue.get(i).at <= task.at) i++;
        queue.add(i, task);
        return true;
    }

    public void removeCallbacks(Runnable run) {
        queue.removeIf(task -> task.run == run);
    }

    public static long nextDelay() {
        return queue.isEmpty() ? -1 : queue.get(0).at - now;
    }

    public static void advance(long millis) {
        long end = now + millis;
        while (!queue.isEmpty() && queue.get(0).at <= end) {
            Task next = queue.remove(0);
            now = next.at;
            next.run.run();
        }
        now = end;
    }
}
