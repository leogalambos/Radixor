/*******************************************************************************
 * Copyright (C) 2026, Leo Galambos
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *
 * 1. Redistributions of source code must retain the above copyright notice,
 *    this list of conditions and the following disclaimer.
 *
 * 2. Redistributions in binary form must reproduce the above copyright notice,
 *    this list of conditions and the following disclaimer in the documentation
 *    and/or other materials provided with the distribution.
 *
 * 3. Neither the name of the copyright holder nor the names of its contributors
 *    may be used to endorse or promote products derived from this software
 *    without specific prior written permission.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
 * AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
 * IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
 * ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE
 * LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR
 * CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF
 * SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS
 * INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN
 * CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE)
 * ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE
 * POSSIBILITY OF SUCH DAMAGE.
 ******************************************************************************/
package org.egothor.stemmer.snowball.compiler;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.egothor.stemmer.internal.v8.CompiledTrieV8;
import org.egothor.stemmer.internal.v8.TrieV8Metadata;
import org.egothor.stemmer.snowball.compiler.snowball.Grammar;
import org.egothor.stemmer.snowball.compiler.snowball.GrammarException;
import org.egothor.stemmer.snowball.compiler.snowball.Parser;

/**
 * Command-line application for compiling and verifying exact Radixor v8 tries.
 * A compiler invocation owns its symbolic working state independently of other
 * invocations. The entry point exits the host process after the invocation.
 */
public final class SnowballCompiler {
    private static final int MAX_GRAMMAR_BYTES = 1 << 20;
    private static final int SUCCESS = 0;
    private static final int INTERNAL_FAILURE = 1;
    private static final int INVALID_INPUT = 2;
    private static final int LOOP_LIMIT = 3;
    private static final int RESOURCE_LIMIT = 4;
    private static final int UNSUPPORTED = 5;
    private static final int VERIFICATION_FAILURE = 6;
    private static final int IO_FAILURE = 7;
    private static final int INTERRUPTED = 130;

    private SnowballCompiler() {
    }

    /**
     * Executes one invocation and terminates with the corresponding exit status.
     *
     * @param arguments the subcommand and its option arguments
     */
    public static void main(final String[] arguments) {
        System.exit(run(arguments, System.out, System.err));
    }

    static int run(final String[] arguments, final PrintStream output, final PrintStream error) {
        try {
            if (arguments.length == 0) {
                usage(error);
                return INVALID_INPUT;
            }
            return switch (arguments[0]) {
                case "compile" -> compile(arguments, output);
                case "compile-published" -> compilePublished(arguments, output);
                case "prepare-java-reference" -> prepareJavaReference(arguments, output);
                case "inspect" -> inspect(arguments, output);
                case "verify", "verify-radixor" -> verify(arguments, output, error);
                case "--help", "help" -> {
                    usage(output);
                    yield SUCCESS;
                }
                default -> throw new IllegalArgumentException("Unrecognized subcommand: " + arguments[0]);
            };
        } catch (GrammarException exception) {
            error.println(exception.getMessage());
            return exception.unsupported() ? UNSUPPORTED : INVALID_INPUT;
        } catch (LoopLimitException exception) {
            error.println(exception.getMessage());
            return LOOP_LIMIT;
        } catch (CompilationLimitException exception) {
            error.println(exception.getMessage());
            return RESOURCE_LIMIT;
        } catch (StackOverflowError | OutOfMemoryError exception) {
            error.println("Compilation exceeded available stack or heap. Reduce input length or symbolic limits.");
            return RESOURCE_LIMIT;
        } catch (UnsupportedGrammarException exception) {
            error.println(exception.getMessage());
            return UNSUPPORTED;
        } catch (CompilationLimits.InterruptedCompilationException exception) {
            error.println("Interrupted.");
            return INTERRUPTED;
        } catch (IllegalArgumentException exception) {
            error.println(exception.getMessage());
            return INVALID_INPUT;
        } catch (IOException exception) {
            if (Thread.currentThread().isInterrupted()) {
                error.println("Interrupted.");
                return INTERRUPTED;
            }
            error.println(exception.getMessage());
            return IO_FAILURE;
        } catch (RuntimeException exception) {
            error.println("Internal Snowball compiler failure: " + exception.getMessage());
            return INTERNAL_FAILURE;
        }
    }

    private static int compile(final String[] arguments, final PrintStream output) throws IOException {
        final Map<String, String> options = parseOptions(arguments,
                Set.of("--input", "--output", "--q", "--r", "--external", "--max-states",
                        "--max-mdd-nodes", "--time-limit", "--source-revision"),
                Set.of("--overwrite", "--diagnose-approximation"));
        final Path source = Path.of(required(options, "--input"));
        final Path target = options.containsKey("--output") ? Path.of(options.get("--output")) : defaultOutput(source);
        if (Files.exists(target) && Files.isSameFile(source, target)) {
            throw new IllegalArgumentException("The grammar source and output artifact must be different files.");
        }
        final byte[] bytes;
        try (InputStream input = Files.newInputStream(source)) {
            bytes = input.readNBytes(MAX_GRAMMAR_BYTES + 1);
        }
        return compileBytes(bytes, target, options, output);
    }

    private static int compilePublished(final String[] arguments, final PrintStream output) throws IOException {
        final Map<String, String> options = parseOptions(arguments,
                Set.of("--language", "--source", "--archive", "--output", "--q", "--r", "--max-states",
                        "--max-mdd-nodes", "--time-limit"),
                Set.of("--overwrite", "--diagnose-approximation"));
        final String language = required(options, "--language");
        final Path source = optionalPath(options, "--source");
        final Path archive = optionalPath(options, "--archive");
        if (source != null && archive != null) {
            throw new IllegalArgumentException("Supply only one of --source and --archive.");
        }
        final PublishedSnowballRelease release = new PublishedSnowballRelease();
        final PublishedSnowballRelease.Candidate candidate = release.candidate(language);
        final Path target = options.containsKey("--output") ? Path.of(options.get("--output"))
                : Path.of("build", "snowball", language + ".radixor-v8.gz");
        if (!options.containsKey("--diagnose-approximation")) {
            ArtifactPublisher.checkDestination(target, options.containsKey("--overwrite"));
        }
        options.putIfAbsent("--q", candidate.q());
        options.putIfAbsent("--r", candidate.r());
        options.put("--source-revision", release.revision());
        final boolean optimize = candidate.usesReleaseOptimizations(optionInt(options, "--q", 5),
                optionInt(options, "--r", 12));
        return compileBytes(release.grammar(candidate, source, archive, target), target, options, output, optimize);
    }

    private static int prepareJavaReference(final String[] arguments, final PrintStream output) throws IOException {
        final Map<String, String> options = parseOptions(arguments, Set.of("--output", "--archive"), Set.of());
        OfficialSnowballJava.prepare(Path.of(required(options, "--output")), optionalPath(options, "--archive"), output);
        return SUCCESS;
    }

    private static Path optionalPath(final Map<String, String> options, final String key) {
        return options.containsKey(key) ? Path.of(required(options, key)) : null;
    }

    static int compileBytes(final byte[] bytes, final Path target, final Map<String, String> options,
            final PrintStream output) throws IOException {
        return compileBytes(bytes, target, options, output, false);
    }

    private static int compileBytes(final byte[] bytes, final Path target, final Map<String, String> options,
            final PrintStream output, final boolean releaseProfile) throws IOException {
        if (bytes.length > MAX_GRAMMAR_BYTES) {
            throw new CompilationLimitException("The grammar exceeds the 1 MiB source size limit.");
        }
        final boolean overwrite = options.containsKey("--overwrite");
        final CompilationLimits defaults = CompilationLimits.defaults();
        final CompilationLimits limits = new CompilationLimits(
                optionLong(options, "--max-states", defaults.maxStates()),
                optionLong(options, "--max-mdd-nodes", defaults.maxMddNodes()),
                optionLong(options, "--time-limit", defaults.timeLimitSeconds()),
                options.containsKey("--diagnose-approximation"));
        final int q = optionInt(options, "--q", 5);
        final int r = optionInt(options, "--r", 12);
        if (q < 0 || q == Integer.MAX_VALUE || r < 0 || r > V8Encoder.MAX_INPUT_LENGTH) {
            throw new IllegalArgumentException("--q must be between 0 and 2147483646 and --r between 0 and 4096.");
        }
        if (!limits.diagnoseApproximation()) {
            ArtifactPublisher.checkDestination(target, overwrite);
        }
        final CompilationLimits.Budget budget = new CompilationLimits.Budget(limits.timeLimitSeconds());
        final Grammar grammar = parseGrammar(bytes);
        final String external = options.getOrDefault("--external", grammar.externals().get(0));
        if (!grammar.externals().contains(external)) {
            throw new IllegalArgumentException("The requested routine is not a declared external.");
        }
        final PublishedCompilation.Plan plan = releaseProfile && !limits.diagnoseApproximation()
                ? PublishedCompilation.plan(grammar, external, r, budget) : PublishedCompilation.Plan.plain(grammar, r);
        final Exploration result = explore(plan, external, q, r, limits, budget);
        final Explorer explorer = result.explorer();
        if (limits.diagnoseApproximation()) {
            output.println("Approximation count: " + explorer.approximations());
            if (explorer.firstApproximation() != null) {
                output.println("First approximation: " + explorer.firstApproximation());
                return UNSUPPORTED;
            }
            return SUCCESS;
        }

        final PublishedCompilation.Plan effective = result.plan();
        final boolean restricted = effective.reach() != null && !effective.reach().lengthening().isEmpty();
        final TrieNode root;
        try {
            root = new TrieBuilder(budget).build(result.sets(), restricted);
        } catch (OutOfMemoryError | StackOverflowError exception) {
            throw new CompilationLimitException("Trie construction exceeded the available heap or stack.");
        }
        final V8Encoder encoder = new V8Encoder(root, budget);
        final String sourceRevision = options.getOrDefault("--source-revision", "");
        final String manifestVersion = SnowballCompiler.class.getPackage().getImplementationVersion();
        final String compilerRevision = manifestVersion == null ? "radixor-snowball-v8-development" : manifestVersion;
        final RewriteFilter input = effective.input();
        final RewriteFilter postFilter = effective.finishedOutput();
        encoder.validateSize(sourceRevision, compilerRevision, input, postFilter);
        final byte[] grammarDigest = V8Encoder.sha256().digest(bytes);
        final int patchCap = Math.max(r, explorer.maxResultLength());
        final int outputCap = FilterReach.of(postFilter, patchCap).maxLength();
        final String fingerprint = ArtifactPublisher.publish(target, overwrite, temporary -> {
            final String encoded = encoder.write(temporary, q, r, effective.keyCap(), outputCap, grammarDigest,
                    sourceRevision, compilerRevision, input, postFilter);
            V8Encoder.validateCompressedSize(temporary);
            final CompiledTrieV8 check = CompiledTrieV8.load(temporary);
            if (!check.fingerprint().equals(encoded)) {
                throw new IOException("The encoder and decoder reported different v8 fingerprints.");
            }
            budget.checkTime("validating the staged artifact");
            return encoded;
        });
        output.println(fingerprint);
        return SUCCESS;
    }

    private record Exploration(PublishedCompilation.Plan plan, Explorer explorer, List<Explorer.PatchSets> sets) {
    }

    private static Exploration explore(final PublishedCompilation.Plan plan, final String external,
            final int q, final int r, final CompilationLimits limits, final CompilationLimits.Budget budget) {
        final Explorer explorer = new Explorer(plan.core(), external, q, limits, budget, plan.characterMaps());
        explorer.deferMaps(plan.deferred());
        if (plan.reach() != null) {
            explorer.restrictLongWords(r, plan.reach().lengthening(), plan.reach().growth());
        }
        final List<Explorer.PatchSets> sets = new ArrayList<>(plan.keyCap() + 1);
        for (int length = 0; length <= plan.keyCap(); length++) {
            try {
                sets.add(explorer.patchSets(length));
            } catch (Explorer.DeferralException exception) {
                if (!plan.deferred().isEmpty()) {
                    sets.clear();
                    return explore(plan.withoutDeferral(), external, q, r, limits, budget);
                }
                throw exception;
            } catch (CompilationLimitException exception) {
                throw new CompilationLimitException(exception.getMessage() + " At " + explorer.location() + '.');
            } catch (OutOfMemoryError | StackOverflowError exception) {
                throw new CompilationLimitException("Symbolic exploration exceeded the available heap or stack at "
                        + explorer.location() + '.');
            }
        }
        return new Exploration(plan, explorer, sets);
    }

    private static Grammar parseGrammar(final byte[] bytes) {
        try {
            final String source = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            final Grammar grammar = Parser.parse(source);
            if (grammar.externals().isEmpty()) {
                throw new GrammarException(0, "The grammar has no external stem routine.");
            }
            return grammar;
        } catch (CharacterCodingException exception) {
            throw new GrammarException(0, "The grammar is not valid UTF-8.");
        }
    }

    private static int inspect(final String[] arguments, final PrintStream output) throws IOException {
        if (arguments.length != 2) {
            throw new IllegalArgumentException("Usage: inspect FILE");
        }
        final CompiledTrieV8 stemmer = CompiledTrieV8.load(Path.of(arguments[1]));
        final TrieV8Metadata metadata = stemmer.metadata();
        output.println("fingerprint=" + stemmer.fingerprint());
        output.println("metadata=" + metadata);
        return SUCCESS;
    }

    private static int verify(final String[] arguments, final PrintStream output, final PrintStream error)
            throws IOException {
        final Map<String, String> options = parseOptions(arguments, Set.of("--trie", "--vocabulary", "--expected"),
                Set.of());
        final CompiledTrieV8 stemmer = CompiledTrieV8.load(Path.of(required(options, "--trie")));
        final Path vocabulary = Path.of(required(options, "--vocabulary"));
        final Path expected = Path.of(required(options, "--expected"));
        try (BufferedReader words = Files.newBufferedReader(vocabulary, StandardCharsets.UTF_8);
                BufferedReader stems = Files.newBufferedReader(expected, StandardCharsets.UTF_8)) {
            long line = 0;
            long checked = 0;
            long skipped = 0;
            while (true) {
                final String word = words.readLine();
                final String reference = stems.readLine();
                line++;
                if (Thread.currentThread().isInterrupted()) {
                    throw new CompilationLimits.InterruptedCompilationException();
                }
                if (word == null || reference == null) {
                    if (word != null || reference != null) {
                        error.println("Vocabulary and expected output have different line counts at line " + line + '.');
                        return VERIFICATION_FAILURE;
                    }
                    break;
                }
                if (word.length() > stemmer.maxInputLength()) {
                    skipped++;
                    continue;
                }
                final String actual = stemmer.stem(word);
                if (!actual.equals(reference.isEmpty() ? word : reference)) {
                    error.println("Stemming differs from the expected output at line " + line + '.');
                    return VERIFICATION_FAILURE;
                }
                checked++;
            }
            if (checked == 0) {
                error.println("No vocabulary entries were inside the compiled input domain.");
                return VERIFICATION_FAILURE;
            }
            output.println("OK: " + checked + " compared, " + skipped + " out of domain.");
            return SUCCESS;
        }
    }

    static Map<String, String> parseOptions(final String[] arguments, final Set<String> valueOptions,
            final Set<String> flags) {
        final Map<String, String> parsed = new HashMap<>();
        for (int index = 1; index < arguments.length; index++) {
            final String key = arguments[index];
            final String value;
            if (valueOptions.contains(key)) {
                if (index + 1 == arguments.length || arguments[index + 1].startsWith("--")) {
                    throw new IllegalArgumentException("Missing value for " + key + '.');
                }
                value = arguments[++index];
            } else if (flags.contains(key)) {
                value = "";
            } else {
                throw new IllegalArgumentException("Unrecognized option: " + key);
            }
            if (parsed.putIfAbsent(key, value) != null) {
                throw new IllegalArgumentException("Repeated option: " + key);
            }
        }
        return parsed;
    }

    static String required(final Map<String, String> options, final String key) {
        final String value = options.get(key);
        if (value == null || value.isEmpty()) {
            throw new IllegalArgumentException("Missing option " + key + '.');
        }
        return value;
    }

    private static long optionLong(final Map<String, String> options, final String key, final long defaultValue) {
        try {
            return options.containsKey(key) ? Long.parseLong(options.get(key)) : defaultValue;
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("Invalid integer for " + key + '.', exception);
        }
    }

    private static int optionInt(final Map<String, String> options, final String key, final int defaultValue) {
        final long value = optionLong(options, key, defaultValue);
        if (value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Integer out of range for " + key + '.');
        }
        return (int) value;
    }

    private static Path defaultOutput(final Path source) {
        final String name = source.getFileName().toString();
        final String base = name.endsWith(".sbl") ? name.substring(0, name.length() - 4) : name;
        return Path.of("build", "snowball", base + ".radixor-v8.gz");
    }

    private static void usage(final PrintStream output) {
        output.println("radixor-snowball compile --input GRAMMAR [--output TRIE] [--q Q] [--r R] [--overwrite]");
        output.println("radixor-snowball compile-published --language ID [--source SOURCE | --archive TARBALL]"
                + " [--output TRIE] [--q Q] [--r R] [--overwrite]");
        output.println("radixor-snowball prepare-java-reference --output CLASS_DIRECTORY [--archive TARBALL]");
        output.println("radixor-snowball inspect TRIE");
        output.println("radixor-snowball verify --trie TRIE --vocabulary WORDS --expected STEMS");
    }
}
