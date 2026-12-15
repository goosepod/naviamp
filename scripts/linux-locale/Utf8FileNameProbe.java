import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/** Creates, lists and reads a file whose name needs a Unicode file-name charset. */
public final class Utf8FileNameProbe {
    private static final String NAME = "Bj\u00f6rk \u2013 J\u00f3ga \u6771\u4eac.flac";

    public static void main(String[] args) throws Exception {
        System.out.println("sun.jnu.encoding=" + System.getProperty("sun.jnu.encoding"));
        System.out.println("file.encoding=" + System.getProperty("file.encoding"));
        System.out.println("locale=" + Locale.getDefault(Locale.Category.FORMAT) + "/" + Locale.getDefault(Locale.Category.DISPLAY));
        System.out.println("LC_ALL=" + System.getenv("LC_ALL") + " LC_CTYPE=" + System.getenv("LC_CTYPE") + " LANG=" + System.getenv("LANG"));
        Path directory = Files.createDirectories(Path.of(args[0]));
        Path file = directory.resolve(NAME);
        Files.writeString(file, NAME);
        List<String> listed;
        try (var entries = Files.list(directory)) {
            listed = entries.map(path -> path.getFileName().toString()).collect(Collectors.toList());
        }
        if (!listed.contains(NAME)) throw new AssertionError("Listing did not return " + NAME + ": " + listed);
        if (!Files.readString(file).equals(NAME)) throw new AssertionError("Read back different contents");
        Files.delete(file);
        System.out.println("created, listed and read " + NAME);
    }
}
