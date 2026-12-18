package eu.peikov.conan.core.extensions;

public record ConanSnippet(
        String id,
        String category,
        String title,
        String description,
        String targetFileType,
        String content) {
}
