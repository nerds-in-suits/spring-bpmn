package de.nemeses.spring.bpmn.dmn.feel;

import java.util.List;

import de.nemeses.spring.bpmn.exec.ProcessEngineException;

/**
 * Reads the tokens of a FEEL text for {@link FeelConverter}: symbols, keywords, number and string literals and names.
 * Whitespace between tokens is skipped.
 */
class FeelScanner {

    private final String text;
    private int position;

    FeelScanner(final String text) {
        this.text = text;
    }

    int mark() {
        return this.position;
    }

    void reset(final int to) {
        this.position = to;
    }

    boolean atEnd() {
        this.skipWhitespace();
        return this.position >= this.text.length();
    }

    /**
     * @param token a symbol, e.g. {@code <=}, or a keyword, e.g. {@code and}, which must not continue as a name
     * @return whether the next token is the given one
     */
    boolean peek(final String token) {
        this.skipWhitespace();
        if (!this.text.startsWith(token, this.position)) {
            return false;
        }
        final int end = this.position + token.length();
        return !FeelScanner.isNamePart(token.charAt(token.length() - 1)) || end >= this.text.length()
                || !FeelScanner.isNamePart(this.text.charAt(end));
    }

    /**
     * @return whether the next token is the given one, which is then consumed
     */
    boolean accept(final String token) {
        if (this.peek(token)) {
            this.position += token.length();
            return true;
        }
        return false;
    }

    /**
     * Accepts a keyword of several words, e.g. {@code date and time}, with any whitespace between them.
     *
     * @return whether the next tokens are the words, which are then consumed
     */
    boolean acceptWords(final String phrase) {
        final int start = this.position;
        for (final String word : phrase.split(" ")) {
            if (!this.accept(word)) {
                this.position = start;
                return false;
            }
        }
        return true;
    }

    void expect(final String token) throws ProcessEngineException {
        if (!this.accept(token)) {
            throw this.unexpected("'" + token + "'");
        }
    }

    /**
     * @return the next number literal, consumed, {@code null} if the next token is none
     */
    String number() {
        this.skipWhitespace();
        final int start = this.position;
        this.skipDigits();
        if (this.position + 1 < this.text.length() && this.text.charAt(this.position) == '.'
                && Character.isDigit(this.text.charAt(this.position + 1))) {
            this.position++;
            this.skipDigits();
        }
        return start == this.position ? null : this.text.substring(start, this.position);
    }

    /**
     * @return the content of the next string literal with its escapes resolved, consumed, {@code null} if the next
     *         token is none
     * @throws ProcessEngineException if the literal is not terminated
     */
    String string() throws ProcessEngineException {
        if (!this.accept("\"")) {
            return null;
        }
        final StringBuilder content = new StringBuilder();
        while (this.position < this.text.length()) {
            final char next = this.text.charAt(this.position++);
            if (next == '"') {
                return content.toString();
            }
            content.append(next == '\\' ? this.escaped() : String.valueOf(next));
        }
        throw new ProcessEngineException("The string literal is not terminated.");
    }

    private String escaped() throws ProcessEngineException {
        if (this.position >= this.text.length()) {
            throw new ProcessEngineException("The string literal is not terminated.");
        }
        final char escape = this.text.charAt(this.position++);
        return switch (escape) {
        case 'n' -> "\n";
        case 'r' -> "\r";
        case 't' -> "\t";
        case 'u' -> this.unicode();
        default -> String.valueOf(escape);
        };
    }

    private String unicode() throws ProcessEngineException {
        final int end = this.position + 4;
        try {
            final String code = this.text.substring(this.position, end);
            this.position = end;
            return String.valueOf((char) Integer.parseInt(code, 16));
        } catch (final IndexOutOfBoundsException | NumberFormatException e) {
            throw new ProcessEngineException("The string literal has an invalid unicode escape.", e);
        }
    }

    /**
     * @param names the names in scope, longest first
     * @return the longest of the names the text continues with, consumed, {@code null} if it continues with none
     */
    String name(final List<String> names) {
        this.skipWhitespace();
        for (final String name : names) {
            if (!name.isEmpty() && this.peek(name)) {
                this.position += name.length();
                return name;
            }
        }
        return null;
    }

    /**
     * @return the next word of letters, digits and underscores, consumed, {@code null} if there is none
     */
    String word() {
        this.skipWhitespace();
        final int start = this.position;
        while (this.position < this.text.length() && FeelScanner.isNamePart(this.text.charAt(this.position))) {
            this.position++;
        }
        return start == this.position ? null : this.text.substring(start, this.position);
    }

    /**
     * @param expected what was expected, for the message
     * @return an exception that names the unexpected rest of the text
     */
    ProcessEngineException unexpected(final String expected) {
        return new ProcessEngineException((this.atEnd() ? "The end" : "'" + this.text.substring(this.position) + "'")
                + " was found where " + expected + " was expected.");
    }

    private void skipDigits() {
        while (this.position < this.text.length() && Character.isDigit(this.text.charAt(this.position))) {
            this.position++;
        }
    }

    private void skipWhitespace() {
        while (this.position < this.text.length() && Character.isWhitespace(this.text.charAt(this.position))) {
            this.position++;
        }
    }

    private static boolean isNamePart(final char character) {
        return Character.isLetterOrDigit(character) || character == '_';
    }
}
