import java.io.File;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.Instruction;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.JarFile;

/**
 * Checks that GrimAC knows the Minecraft version Geyser joins the server as.
 *
 * <p>GrimAC reads a client newer than it knows with the newest packet numbers
 * it has. Where those differ from the client's, it misreads the packets and
 * kicks the player, so every Bedrock player.
 *
 * <p>Both numbers are Minecraft protocol versions. Geyser's is read from the
 * bytecode of the codec it connects with, since running that needs Paper's
 * libraries. GrimAC's is the newest its bundled packetevents says it knows.
 *
 * <p>Usage: java CheckGrimKnowsGeyser.java &lt;Geyser jar&gt; &lt;GrimAC jar&gt;
 */
public class CheckGrimKnowsGeyser {
    private static final String CODEC = "org/geysermc/mcprotocollib/protocol/codec/MinecraftCodec.class";
    // GrimAC's build relocates packetevents, to a package that varies by release.
    private static final String CLIENT_VERSION = "/packetevents/protocol/player/ClientVersion.class";

    /**
     * A protocol GrimAC doesn't know but reads right, found by hand to have the
     * same packet numbers as the newest it does; 0 when there is none.
     */
    private static final int SAME_PACKETS_PROTOCOL = 0;

    public static void main(String[] args) throws Exception {
        File geyserJar = new File(args[0]);
        File grimJar = new File(args[1]);

        int geyser;
        String minecraft;
        try (JarFile jar = new JarFile(geyserJar)) {
            ClassModel codec = ClassFile.of().parse(jar.getInputStream(jar.getEntry(CODEC)).readAllBytes());
            geyser = (int) argument(codec, "protocolVersion");
            minecraft = (String) argument(codec, "minecraftVersion");
        }

        int grim;
        try (URLClassLoader loader = new URLClassLoader(new URL[] {grimJar.toURI().toURL()})) {
            Class<?> clientVersion = loader.loadClass(clientVersionClass(grimJar));
            Object latest = clientVersion.getMethod("getLatest").invoke(null);
            grim = (int) clientVersion.getMethod("getProtocolVersion").invoke(latest);
        }

        if (geyser > grim && geyser != SAME_PACKETS_PROTOCOL) {
            System.err.printf("error: Geyser joins as Minecraft %s (protocol %d), and GrimAC knows none past protocol"
                    + " %d, so it can kick every Bedrock player: bump GrimAC to a build that knows %s, or see the"
                    + " README's \"Changing a plugin, datapack or the Paper build\"%n", minecraft, geyser, grim, minecraft);
            System.exit(1);
        }
        System.out.printf("GrimAC can read Minecraft %s (protocol %d), which Geyser joins as%n", minecraft, geyser);
    }

    /** The constant <code>codec</code> passes in its one call to <code>method</code>. */
    private static Object argument(ClassModel codec, String method) {
        List<Object> found = new ArrayList<>();
        for (MethodModel caller : codec.methods()) {
            CodeElement previous = null;
            for (CodeElement element : caller.code().map(CodeModel::elementList).orElse(List.of())) {
                if (!(element instanceof Instruction)) {
                    continue;
                }
                if (element instanceof InvokeInstruction call && call.name().equalsString(method)) {
                    found.add(previous instanceof ConstantInstruction constant ? constant.constantValue() : call);
                }
                previous = element;
            }
        }
        if (found.size() != 1 || found.getFirst() instanceof InvokeInstruction) {
            throw new IllegalStateException("expected one " + method + "(<constant>) in " + CODEC + ", found " + found);
        }
        return found.getFirst();
    }

    private static String clientVersionClass(File grimJar) throws Exception {
        try (JarFile jar = new JarFile(grimJar)) {
            List<String> found = jar.stream().map(entry -> entry.getName())
                    .filter(name -> name.endsWith(CLIENT_VERSION)).toList();
            if (found.size() != 1) {
                throw new IllegalStateException("expected one " + CLIENT_VERSION + " in " + grimJar + ", found " + found);
            }
            return found.getFirst().replace('/', '.').replaceAll("\\.class$", "");
        }
    }
}
