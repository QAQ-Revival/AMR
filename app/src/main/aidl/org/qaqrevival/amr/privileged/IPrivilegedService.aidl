package org.qaqrevival.amr.privileged;

/**
 * File access that runs as root (libsu RootService) or as shell (Shizuku UserService).
 * Paths are absolute. Failures throw IllegalStateException with a readable message.
 */
interface IPrivilegedService {
    /** Shizuku tears the service down through this transaction. */
    void destroy() = 16777114;

    int uid() = 1;

    /** Service build, to rebind after an app update. */
    int version() = 2;

    /** "d|f\tsize\tmtimeMillis\townerUid", or null when the path does not exist. */
    String stat(String path) = 3;

    /** Children as "d|f\tsize\tmtimeMillis\townerUid\tname"; empty when missing. */
    String[] list(String path) = 4;

    ParcelFileDescriptor openRead(String path) = 5;

    /** Creates parent folders and truncates. */
    ParcelFileDescriptor openWrite(String path) = 6;

    boolean mkdirs(String path) = 7;

    boolean delete(String path, boolean recursive) = 8;

    /**
     * Replaces [to] atomically and gives it the group, mode and label of the folder it lands in.
     * The owner stays the service's own (root or shell): that is how a file this app wrote is
     * told from one the game wrote.
     */
    boolean rename(String from, String to) = 9;

    boolean copy(String from, String to) = 10;

    String md5(String path) = 11;

    boolean forceStop(String packageName) = 12;

    boolean isRunning(String packageName) = 13;

    long freeSpace(String path) = 14;

    /** Every file under [root] (recursive) whose name ends with one of [suffixes], as "size\tmtime\tpath". */
    String[] find(String root, in String[] suffixes, int maxDepth, int limit) = 15;

    /** Every file under [root] (recursive) that [owner] does not own, as "size\tmtime\townerUid\tpath". */
    String[] strangers(String root, int owner, int limit) = 16;
}
