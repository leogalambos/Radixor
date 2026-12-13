/*
 * Copyright (C) 2026, Leo Galambos
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.egothor.stemmer.snowball.compiler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.egothor.stemmer.internal.v8.CompiledTrieV8;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SnowballCompilerTest {
    private static final String GRAMMAR = "externals ( stem ) define stem as backwards ( [ 's' ] delete )";

    @TempDir
    Path directory;

    @Test
    void rejectsModifiedPublishedGrammarAndArchive() throws IOException {
        final Path wrong = Files.writeString(this.directory.resolve("unverified.sbl"), GRAMMAR);
        final Path trie = this.directory.resolve("published.gz");
        for (String input : new String[] {"--source", "--archive"}) {
            final Result result = invoke("compile-published", "--language", "czech",
                    input, wrong.toString(), "--output", trie.toString());
            assertEquals(7, result.status(), result.error());
            assertTrue(result.error().contains("SHA-256 mismatch"));
            assertFalse(Files.exists(trie));
        }
        final Result javaReference = invoke("prepare-java-reference", "--archive", wrong.toString(),
                "--output", this.directory.resolve("classes").toString());
        assertEquals(7, javaReference.status());
        assertFalse(Files.exists(this.directory.resolve("classes")));
    }

    @Test
    void rejectsUnlistedPublishedAlgorithmBeforeAcquisition() throws IOException {
        final Path trie = this.directory.resolve("unlisted.gz");
        final Result result = invoke("compile-published", "--language", "../not-an-algorithm", "--output",
                trie.toString());
        assertEquals(2, result.status(), result.error());
        assertFalse(Files.exists(trie));
    }

    @Test
    void roundTripsExactGraphAndMetadataWithDeterministicFingerprint() throws IOException {
        final Path grammar = Files.writeString(this.directory.resolve("sample.sbl"), GRAMMAR);
        final Path trie = this.directory.resolve("sample.gz");
        final Result compiled = invoke("compile", "--input", grammar.toString(), "--output", trie.toString(),
                "--q", "4", "--r", "5", "--source-revision", "test-revision");
        assertEquals(0, compiled.status(), compiled.error());
        final CompiledTrieV8 stemmer = CompiledTrieV8.load(trie);
        final String deletion = new String(new char[] {'s'});
        assertSame(deletion, stemmer.stem(deletion));
        assertEquals("cat", stemmer.stem("cats"));
        assertEquals("Cat", stemmer.stem("Cat"));
        assertEquals("", stemmer.stem(""));
        assertEquals("\ud83d\ude00", stemmer.stem("\ud83d\ude00s"));
        assertEquals(4, stemmer.metadata().loopLimit());
        assertEquals(5, stemmer.metadata().keyLengthCap());
        assertEquals("test-revision", stemmer.metadata().sourceRevision());
        assertFalse(stemmer.metadata().filtered());
        assertEquals(compiled.output().strip(), stemmer.fingerprint());
        assertEquals(compiled.output(), invoke("compile", "--input", grammar.toString(), "--output",
                this.directory.resolve("second.gz").toString(), "--q", "4", "--r", "5",
                "--source-revision", "test-revision").output());
        assertTrue(invoke("inspect", trie.toString()).output().contains(stemmer.fingerprint()));
    }

    @Test
    void retainsSubstringResultAcrossRepeatedAmongExecutions() throws IOException {
        final Path grammar = Files.writeString(this.directory.resolve("substring.sbl"),
                "externals ( stem ) define stem as ( substring loop 2 among ( 'a' ( attach 'x' ) '' ) )");
        final Path trie = this.directory.resolve("substring.gz");
        final Result compiled = invoke("compile", "--input", grammar.toString(), "--output", trie.toString(),
                "--r", "2");
        assertEquals(0, compiled.status(), compiled.error());
        assertEquals("axxb", CompiledTrieV8.load(trie).stem("ab"));
    }

    @Test
    void startsWithAnEmptySliceAtTheBeginningOfTheInput() throws IOException {
        final Path grammar = Files.writeString(this.directory.resolve("slice.sbl"),
                "externals ( stem ) define stem as <- 'x'");
        final Path trie = this.directory.resolve("slice.gz");
        final Result compiled = invoke("compile", "--input", grammar.toString(), "--output", trie.toString(),
                "--r", "2");
        assertEquals(0, compiled.status(), compiled.error());
        assertEquals("xa", CompiledTrieV8.load(trie).stem("a"));
    }

    @Test
    void recognizesInitializationAfterAnInfallibleSliceMarker() throws IOException {
        final Path grammar = Files.writeString(this.directory.resolve("initialized.sbl"),
                "booleans ( seen ) routines ( init ) externals ( stem ) "
                + "define init as ( [ unset seen ] ) "
                + "define stem as ( do init do ( seen attach 'x' ) set seen )");
        final Path trie = this.directory.resolve("initialized.gz");
        final Result compiled = invoke("compile", "--input", grammar.toString(), "--output", trie.toString(),
                "--r", "2");
        assertEquals(0, compiled.status(), compiled.error());
        final CompiledTrieV8 stemmer = CompiledTrieV8.load(trie);
        assertEquals("a", stemmer.stem("a"));
        assertEquals("a", stemmer.stem("a"));
    }

    @Test
    void rejectsInputsWhoseResultMayDependOnAnEarlierInvocation() throws IOException {
        final Path grammar = Files.writeString(this.directory.resolve("stateful.sbl"),
                "booleans ( seen ) routines ( prior ) externals ( stem ) "
                + "define prior as seen define stem as ( do ( prior attach 'x' ) set seen )");
        final Path trie = this.directory.resolve("stateful.gz");
        final Result compiled = invoke("compile", "--input", grammar.toString(), "--output", trie.toString(),
                "--r", "2");
        assertEquals(5, compiled.status(), compiled.error());
        assertTrue(compiled.error().contains("entry-live variable 'seen'"));
        assertFalse(Files.exists(trie));
    }

    @Test
    void verificationReturnsFailureOnFirstMismatch() throws IOException {
        final Path grammar = Files.writeString(this.directory.resolve("sample.sbl"), GRAMMAR);
        final Path trie = this.directory.resolve("sample.gz");
        final Result compiled = invoke("compile", "--input", grammar.toString(), "--output", trie.toString(),
                "--r", "4");
        assertEquals(0, compiled.status(), compiled.error());
        final Path words = Files.writeString(this.directory.resolve("words"), "cats\ns\n");
        final Path stems = Files.writeString(this.directory.resolve("stems"), "cat\n\n");
        final String[] arguments = {"verify", "--trie", trie.toString(), "--vocabulary", words.toString(),
                "--expected", stems.toString()};
        assertEquals(0, invoke(arguments).status());
        Files.writeString(stems, "wrong\n\n");
        final Result mismatch = invoke(arguments);
        assertEquals(6, mismatch.status());
        assertFalse(mismatch.output().contains("OK"));
    }

    @Test
    void rejectsLoopAndMddLimitWithoutPublishing() throws IOException {
        final Path grammar = Files.writeString(this.directory.resolve("sample.sbl"),
                "externals ( stem ) define stem as repeat true");
        final Path trie = this.directory.resolve("sample.gz");
        assertEquals(3, invoke("compile", "--input", grammar.toString(), "--output", trie.toString(),
                "--q", "1", "--r", "0").status());
        Files.writeString(grammar, GRAMMAR);
        final Result limited = invoke("compile", "--input", grammar.toString(), "--output", trie.toString(),
                "--r", "4", "--max-mdd-nodes", "1");
        assertEquals(4, limited.status(), limited.error());
        assertTrue(limited.error().contains("length"));
        assertFalse(Files.exists(trie));
    }

    @Test
    void approximationDiagnosticNeverPublishesAProductionArtifact() throws IOException {
        final Path grammar = Files.writeString(this.directory.resolve("sample.sbl"), GRAMMAR);
        final Path trie = this.directory.resolve("sample.gz");
        final Result result = invoke("compile", "--input", grammar.toString(), "--output", trie.toString(),
                "--r", "2", "--diagnose-approximation");
        assertEquals(0, result.status(), result.error());
        assertTrue(result.output().contains("Approximation count: 0"));
        assertFalse(Files.exists(trie));
    }

    private static Result invoke(final String... arguments) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final ByteArrayOutputStream error = new ByteArrayOutputStream();
        try (PrintStream output = new PrintStream(out, true, StandardCharsets.UTF_8);
                PrintStream errors = new PrintStream(error, true, StandardCharsets.UTF_8)) {
            final int status = SnowballCompiler.run(arguments, output, errors);
            return new Result(status, out.toString(StandardCharsets.UTF_8), error.toString(StandardCharsets.UTF_8));
        }
    }

    private record Result(int status, String output, String error) { }
}
