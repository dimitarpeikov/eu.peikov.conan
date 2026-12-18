package eu.peikov.conan.launch;

public final class ConanLaunchConstants {

    private ConanLaunchConstants() {
    }

    public static final String ATTR_PROJECT_NAME = "eu.peikov.conan.launch.projectName";
    public static final String ATTR_EXECUTABLE_PATH = "eu.peikov.conan.launch.executablePath";
    public static final String ATTR_PROGRAM_ARGUMENTS = "eu.peikov.conan.launch.programArguments";
    public static final String ATTR_WORKING_DIRECTORY = "eu.peikov.conan.launch.workingDirectory";
    public static final String ATTR_BUILD_TARGET_ID = "eu.peikov.conan.launch.buildTargetId";
    public static final String ATTR_BUILD_BEFORE_LAUNCH = "eu.peikov.conan.launch.buildBeforeLaunch";

    // Remote GDB debugging attributes
    public static final String ATTR_GDB_EXECUTABLE = "eu.peikov.conan.launch.gdb.executable";
    public static final String ATTR_GDBSERVER_EXECUTABLE = "eu.peikov.conan.launch.gdb.serverExecutable";
    public static final String ATTR_GDBSERVER_PORT = "eu.peikov.conan.launch.gdb.serverPort";
    public static final String ATTR_USE_SSH_TUNNEL = "eu.peikov.conan.launch.gdb.useSshTunnel";
    public static final String ATTR_LOCAL_TUNNEL_PORT = "eu.peikov.conan.launch.gdb.localTunnelPort";
    public static final String ATTR_FETCH_REMOTE_BINARY = "eu.peikov.conan.launch.gdb.fetchRemoteBinary";
    public static final String ATTR_AUTO_SUBSTITUTE_PATH = "eu.peikov.conan.launch.gdb.autoSubstitutePath";
    public static final String ATTR_STOP_AT_MAIN = "eu.peikov.conan.launch.gdb.stopAtMain";
    public static final String ATTR_EXTRA_GDB_COMMANDS = "eu.peikov.conan.launch.gdb.extraCommands";

    // Defaults
    public static final String DEFAULT_GDB = "gdb";
    public static final String DEFAULT_GDBSERVER = "gdbserver";
    public static final int DEFAULT_GDB_PORT = 2345;

    // Standard Eclipse CDT DSF-GDB launch configuration IDs & attribute keys (no hard compile dependency required)
    public static final String CDT_REMOTE_LAUNCH_TYPE = "org.eclipse.cdt.launch.remoteApplicationLaunchType";
    public static final String CDT_LOCAL_LAUNCH_TYPE = "org.eclipse.cdt.launch.applicationLaunchType";
    public static final String CDT_ATTR_PROJECT_NAME = "org.eclipse.cdt.launch.PROJECT_NAME";
    public static final String CDT_ATTR_PROGRAM_NAME = "org.eclipse.cdt.launch.PROGRAM_NAME";
    public static final String CDT_ATTR_PROGRAM_ARGS = "org.eclipse.cdt.launch.PROGRAM_ARGUMENTS";
    public static final String CDT_ATTR_STOP_AT_MAIN = "org.eclipse.cdt.launch.DEBUGGER_STOP_AT_MAIN";
    public static final String CDT_ATTR_STOP_AT_MAIN_SYMBOL = "org.eclipse.cdt.launch.DEBUGGER_STOP_AT_MAIN_SYMBOL";
    public static final String CDT_ATTR_DEBUGGER_START_MODE = "org.eclipse.cdt.launch.DEBUGGER_START_MODE";
    public static final String CDT_ATTR_REMOTE_TCP = "org.eclipse.cdt.dsf.gdb.REMOTE_TCP";
    public static final String CDT_ATTR_HOST = "org.eclipse.cdt.dsf.gdb.HOST";
    public static final String CDT_ATTR_PORT = "org.eclipse.cdt.dsf.gdb.PORT";
    public static final String CDT_ATTR_DEBUG_NAME = "org.eclipse.cdt.dsf.gdb.DEBUG_NAME";
    public static final String CDT_ATTR_GDB_INIT = "org.eclipse.cdt.dsf.gdb.GDB_INIT";
}
