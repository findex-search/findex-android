package dev.findex.agent;

// Runs in the Shizuku user service as the shell user.
interface IScanService {
    // Starts the scan helper with argv and returns the read end of its stdout.
    ParcelFileDescriptor scan(in String[] argv) = 1;
    // stderr of the last helper and its exit code ("" while it runs).
    String lastError() = 2;
    // Shizuku's reserved transaction for stopping the service.
    void destroy() = 16777114;
}
