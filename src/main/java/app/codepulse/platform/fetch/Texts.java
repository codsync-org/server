package app.codepulse.platform.fetch;

import com.fasterxml.jackson.databind.JsonNode;

/** Joins the text fields of a JSON profile into one string to search for a verification code. */
final class Texts {
    private Texts() {}

    static String join(JsonNode node, String... fields) {
        StringBuilder sb = new StringBuilder();
        if (fields.length == 0) {
            node.fields().forEachRemaining(e -> { if (e.getValue().isTextual()) sb.append(e.getValue().asText()).append('\n'); });
        } else {
            for (String f : fields) if (node.path(f).isTextual()) sb.append(node.path(f).asText()).append('\n');
        }
        return sb.toString();
    }
}
