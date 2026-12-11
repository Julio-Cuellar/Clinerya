package com.jclinical.app.quality;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

class NoMojibakeSourceTest {

    private static final Pattern MOJIBAKE = Pattern.compile("\\u00C3[\\u0080-\\u00BF\\u0152\\u0153\\u0160\\u0161\\u0178\\u017D\\u017E\\u2013-\\u203A]|\\u00C2[\\u00A1\\u00BF]|\\u00E2\\u20AC");

    @Test
    void productionJavaAndConfigurationSourcesContainNoMojibake() throws IOException {
        Path repositoryRoot = repositoryRoot();
        List<Path> sourceFiles;
        try (Stream<Path> paths = Files.walk(repositoryRoot)) {
            sourceFiles = paths
                    .filter(Files::isRegularFile)
                    .filter(NoMojibakeSourceTest::isTargetSource)
                    .sorted()
                    .toList();
        }

        List<String> findings = new ArrayList<>();
        for (Path sourceFile : sourceFiles) {
            List<String> lines = Files.readAllLines(sourceFile, StandardCharsets.UTF_8);
            for (int index = 0; index < lines.size(); index++) {
                Matcher matcher = MOJIBAKE.matcher(lines.get(index));
                while (matcher.find()) {
                    findings.add(repositoryRoot.relativize(sourceFile) + ":" + (index + 1) + ": " + matcher.group());
                }
            }
        }

        assertTrue(findings.isEmpty(), () -> "Texto mojibake en código de producción:\n" + String.join("\n", findings));
    }

    private static Path repositoryRoot() {
        Path directory = Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize();
        while (directory != null) {
            if (Files.isDirectory(directory.resolve("clinerya-app"))
                    && Files.isDirectory(directory.resolve("clinerya-core"))) {
                return directory;
            }
            directory = directory.getParent();
        }
        throw new IllegalStateException("No se encontró la raíz del repositorio desde user.dir.");
    }

    private static boolean isTargetSource(Path path) {
        String relativePath = path.toString().replace('\\', '/');
        return (relativePath.matches(".*/src/main/.*\\.java")
                || relativePath.matches(".*/src/main/resources/.+\\.(yml|properties|sql)"));
    }
}
