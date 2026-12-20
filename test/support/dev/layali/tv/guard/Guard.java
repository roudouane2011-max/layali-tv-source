package dev.layali.tv.guard;

/**
 * TEST SUPPORT ONLY — no-op stand-in for the real guard.Guard.
 *
 * The real Guard writes to logcat through android.util.Log and mirrors
 * events into the on-device event log, so it cannot be compiled on a
 * plain JDK. StalkerClient and StremioClient only call Guard.log(...) to
 * record a line, so the harness compiles against this stub: the parser
 * code is type-checked and testable, and the stub keeps the gate honest
 * without dragging Android into it.
 *
 * The real Guard is NOT part of test/sources.txt, so there is no class
 * clash. If you add a call to another Guard member from a class the gate
 * compiles, add the same signature here.
 */
public final class Guard {
    private Guard() { }

    public static void log(Level level, String tag, String message) { }
}
