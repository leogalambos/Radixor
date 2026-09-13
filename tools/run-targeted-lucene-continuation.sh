#!/usr/bin/env bash
###############################################################################
# Copyright (C) 2026, Leo Galambos
# All rights reserved.
#
# Redistribution and use in source and binary forms, with or without
# modification, are permitted provided that the following conditions are met:
#
# 1. Redistributions of source code must retain the above copyright notice,
#    this list of conditions and the following disclaimer.
#
# 2. Redistributions in binary form must reproduce the above copyright notice,
#    this list of conditions and the following disclaimer in the documentation
#    and/or other materials provided with the distribution.
#
# 3. Neither the name of the copyright holder nor the names of its contributors
#    may be used to endorse or promote products derived from this software
#    without specific prior written permission.
#
# THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
# AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
# IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
# ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE
# LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR
# CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF
# SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS
# INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN
# CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE)
# ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE
# POSSIBILITY OF SUCH DAMAGE.
###############################################################################

set -euo pipefail

report_date="${1:-$(date +%F)}"
source_identity="${2:-}"
if [[ -z "${source_identity}" || "${source_identity}" == *[[:space:]]* || "${source_identity}" == *","* ]]; then
    printf 'Usage: %s <report-date> <source-identity>\n' "$0" >&2
    exit 2
fi

project_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${project_root}"

classpath_file="build/reports/jmh/jmh-runtime-classpath.txt"
./gradlew --no-daemon writeJmhRuntimeClasspath
if [[ ! -s "${classpath_file}" ]]; then
    printf 'Gradle did not create %s.\n' "${classpath_file}" >&2
    exit 1
fi
IFS= read -r jmh_classpath < "${classpath_file}"

for governor_file in /sys/devices/system/cpu/cpu*/cpufreq/scaling_governor; do
    governor="$(<"${governor_file}")"
    if [[ "${governor}" != "performance" ]]; then
        printf 'CPU governor is %s in %s; expected performance.\n' "${governor}" "${governor_file}" >&2
        exit 1
    fi
done

campaign="lucene-continuation-${report_date}"
final_report_dir="${project_root}/build/reports/jmh/${campaign}"
if [[ -e "${final_report_dir}" ]]; then
    printf 'Campaign output already exists; refusing to overwrite %s.\n' "${final_report_dir}" >&2
    exit 1
fi
mkdir -p "${project_root}/build/tmp"
working_directory="$(mktemp -d "${project_root}/build/tmp/${campaign}.XXXXXX")"
trap 'rm -rf -- "${working_directory}"' EXIT
report_dir="${working_directory}/report"
tmp_dir="${working_directory}/jmh-tmp"
mkdir -p "${report_dir}" "${tmp_dir}"

classpath_content_manifest="${report_dir}/jmh-runtime-classpath-content.sha256"
bash tools/write-classpath-content-manifest.sh \
    "${classpath_file}" "${classpath_content_manifest}"
jmh_jar="${jmh_classpath%%:*}"

speed_include='^org\.egothor\.stemmer\.benchmark\.MultiLanguageStemmerComparisonBenchmark\.(arabicRadixor|arabicLuceneArabicStemFilter|bulgarianRadixor|bulgarianLuceneBulgarianStemFilter|bengaliRadixor|bengaliLuceneBengaliStemFilter|greekRadixor|greekLuceneGreekStemFilter|indonesianRadixor|indonesianLuceneIndonesianStemFilter|latvianRadixor|latvianLuceneLatvianStemFilter)$'
quality_include='^org\.egothor\.stemmer\.benchmark\.StemmerComparisonBenchmarkQuality\.exactRootAgreement$'
quality_candidates='ARABIC_LUCENE_ARABIC_STEM_FILTER,BULGARIAN_LUCENE_BULGARIAN_STEM_FILTER,BENGALI_LUCENE_BENGALI_STEM_FILTER,GREEK_LUCENE_GREEK_STEM_FILTER,INDONESIAN_LUCENE_INDONESIAN_STEM_FILTER,LATVIAN_LUCENE_LATVIAN_STEM_FILTER'
quality_languages='AR,BG_BG,BN_BD,EL_GR,ID_ID,LV_LV'
selection_file="${report_dir}/selected-speed-benchmarks.txt"

java -Djava.io.tmpdir="${tmp_dir}" -cp "${jmh_classpath}" org.openjdk.jmh.Main \
    "${speed_include}" -l > "${selection_file}"
selected_benchmarks="$(grep -c '^org\.egothor\.stemmer\.benchmark\.' "${selection_file}")"
if [[ "${selected_benchmarks}" -ne 12 ]]; then
    printf 'Expected exactly 12 targeted speed methods; inspect %s.\n' "${selection_file}" >&2
    exit 1
fi

source_patch="${report_dir}/measured-source.patch"
untracked_checksums="${report_dir}/measured-untracked.sha256"
environment_file="${report_dir}/environment.txt"
git diff --binary HEAD > "${source_patch}"
git ls-files --others --exclude-standard -z -- src tools docs build.gradle mkdocs.yml \
    | sort -z \
    | xargs -0 --no-run-if-empty sha256sum > "${untracked_checksums}"
{
    printf 'Campaign: %s\n' "${campaign}"
    printf 'Benchmark start: '
    date --iso-8601=seconds
    printf 'Source identity: %s\n' "${source_identity}"
    printf 'Core base commit: '
    git rev-parse HEAD
    printf 'Measured source patch SHA-256: '
    sha256sum "${source_patch}" | cut -d' ' -f1
    printf 'Untracked source checksum manifest SHA-256: '
    sha256sum "${untracked_checksums}" | cut -d' ' -f1
    printf 'JMH runtime classpath SHA-256: '
    sha256sum "${classpath_file}" | cut -d' ' -f1
    printf 'JMH executable JAR SHA-256: '
    sha256sum "${jmh_jar}" | cut -d' ' -f1
    printf 'JMH runtime classpath content manifest: %s\n' \
        "$(basename "${classpath_content_manifest}")"
    printf 'JMH runtime classpath content manifest SHA-256: '
    sha256sum "${classpath_content_manifest}" | cut -d' ' -f1
    printf '\nJava:\n'
    java -version 2>&1
    printf '\nKernel:\n'
    uname -a
    printf '\nCPU:\n'
    lscpu
    printf '\nCPU governors:\n'
    for governor_file in /sys/devices/system/cpu/cpu*/cpufreq/scaling_governor; do
        printf '%s=' "${governor_file}"
        cat "${governor_file}"
    done
    printf '\nMemory:\n'
    free -h
    printf '\nSelected speed benchmarks:\n'
    cat "${selection_file}"
    printf '\nQuality candidates:\n%s\n' "${quality_candidates}"
    printf '\nWorking tree:\n'
    git status --short
} > "${environment_file}"

./gradlew --no-daemon \
    -PstemmingQualityLanguage="${quality_languages}" \
    stemmingQuality
cp build/reports/stemming-quality/stemming-quality-filtered.csv \
    "${report_dir}/stemming-quality.csv"
python3 tools/merge-stemming-quality-continuation.py \
    --archive docs/benchmarks/data/stemming-quality-2026-09-11.csv \
    --continuation "${report_dir}/stemming-quality.csv" \
    --output "${report_dir}/stemming-quality-${report_date}.csv"

quality_arguments=(
    -f 0
    -wi 0
    -i 1
    -r 1ms
    -t 1
    -bm avgt
    -tu ns
    -rf csv
)
java -Djava.io.tmpdir="${tmp_dir}" -Xms6g -Xmx6g \
    -cp "${jmh_classpath}" org.openjdk.jmh.Main \
    "${quality_include}" -p "candidateName=${quality_candidates}" "${quality_arguments[@]}" \
    -rff "${report_dir}/quality.csv" \
    -o "${report_dir}/quality.txt"

speed_arguments=(
    -f 3
    -wi 3
    -i 5
    -w 1s
    -r 1s
    -t 1
    -bm avgt
    -tu ns
    -jvmArgsAppend "-Djava.io.tmpdir=${tmp_dir} -Xms6g -Xmx6g"
    -rf csv
)
java -Djava.io.tmpdir="${tmp_dir}" -Xms512m -Xmx1g \
    -cp "${jmh_classpath}" org.openjdk.jmh.Main \
    "${speed_include}" "${speed_arguments[@]}" \
    -rff "${report_dir}/speed.csv" \
    -o "${report_dir}/speed.txt"

{
    printf '\nQuality report SHA-256: '
    sha256sum "${report_dir}/quality.csv" | cut -d' ' -f1
    printf 'Pairwise quality continuation SHA-256: '
    sha256sum "${report_dir}/stemming-quality.csv" | cut -d' ' -f1
    printf 'Merged pairwise quality snapshot SHA-256: '
    sha256sum "${report_dir}/stemming-quality-${report_date}.csv" | cut -d' ' -f1
    printf 'Speed report SHA-256: '
    sha256sum "${report_dir}/speed.csv" | cut -d' ' -f1
    printf 'Benchmark end: '
    date --iso-8601=seconds
} >> "${environment_file}"

mkdir -p "$(dirname "${final_report_dir}")"
mv -T -- "${report_dir}" "${final_report_dir}"
printf 'Published completed campaign atomically to %s.\n' "${final_report_dir}"
