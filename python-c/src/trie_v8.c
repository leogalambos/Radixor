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
/* Native reader and stemmer for the canonical Radixor v8 payload.
 * The Python facade owns transport framing and payload authentication.
 */
#define PY_SSIZE_T_CLEAN
#include <Python.h>
#include <stdint.h>
#include <string.h>

#define V8_BODY_LIMIT ((size_t)128 * 1024 * 1024 - 32)
#define V8_ALLOCATION_LIMIT ((size_t)512 * 1024 * 1024)
#define V8_NO_ACTION (-1)
#define V8_ORIGINAL (-2)
#define V8_UNITS_BYTES 2
#define V8_GROUP_MEMBER_BYTES 6
#define V8_LENGTH_LIMIT 65536
#define V8_INLINE_UNITS 128

typedef struct {
    const uint8_t *bytes;
    int32_t length;
} V8Text;

typedef struct {
    V8Text command;
    int32_t consumed;
    int32_t delta;
} V8Patch;

typedef struct {
    const uint8_t *members;
    int32_t groups;
    int32_t fallback;
    int32_t count;
} V8Group;

typedef struct {
    int32_t table;
    int32_t child_start;
    int32_t end;
    int32_t early;
} V8Node;

typedef struct {
    const uint8_t *members;
    int32_t count;
    uint8_t negated;
} V8Class;

typedef struct {
    V8Class characters;
    uint8_t tag;
} V8Context;

typedef struct {
    V8Context left;
    V8Context right;
    V8Class *pattern;
    int32_t width;
    V8Text replacement;
} V8Rule;

typedef struct {
    V8Rule *rules;
    int32_t count;
    int32_t minimum_length;
    int32_t rewrite_limit;
} V8Pass;

typedef struct {
    V8Pass *passes;
    int32_t count;
} V8Filter;

typedef struct {
    PyObject_HEAD
    PyObject *payload;
    PyObject *metadata;
    V8Patch *patches;
    V8Group *tables;
    V8Node *nodes;
    int32_t *children;
    V8Filter input;
    V8Filter output;
    int32_t node_count;
    int32_t max_length;
    int32_t key_cap;
    int32_t output_cap;
} TrieV8Core;

typedef struct {
    const uint8_t *cursor;
    const uint8_t *end;
    size_t allocation_left;
    int32_t text_left;
    int32_t passes_left;
    int32_t rules_left;
    int32_t classes_left;
    int32_t class_members_left;
} V8Reader;

static uint16_t v8_u16(const uint8_t *bytes)
{
    return (uint16_t)(((uint16_t)bytes[0] << 8) | bytes[1]);
}

static uint32_t v8_u32(const uint8_t *bytes)
{
    return ((uint32_t)bytes[0] << 24) | ((uint32_t)bytes[1] << 16)
        | ((uint32_t)bytes[2] << 8) | bytes[3];
}

static int v8_invalid(const char *message)
{
    PyErr_SetString(PyExc_ValueError, message);
    return 0;
}

static int v8_fail_stem(const char *message)
{
    PyErr_SetString(PyExc_RuntimeError, message);
    return 0;
}

static const uint8_t *v8_take(V8Reader *reader, size_t count)
{
    if (count > (size_t)(reader->end - reader->cursor)) {
        v8_invalid("Truncated Radixor v8 payload.");
        return NULL;
    }
    const uint8_t *bytes = reader->cursor;
    reader->cursor += count;
    return bytes;
}

static int v8_byte(V8Reader *reader, uint8_t *value)
{
    const uint8_t *bytes = v8_take(reader, 1);
    if (!bytes) {
        return 0;
    }
    *value = bytes[0];
    return 1;
}

static int v8_int(V8Reader *reader, int32_t minimum, int32_t maximum, int32_t *value, const char *field)
{
    const uint8_t *bytes = v8_take(reader, 4);
    if (!bytes) {
        return 0;
    }
    const uint32_t raw = v8_u32(bytes);
    const int64_t number = raw <= INT32_MAX ? (int64_t)raw : (int64_t)raw - INT64_C(4294967296);
    if (number < minimum || number > maximum) {
        PyErr_Format(PyExc_ValueError, "Radixor v8 %s is outside the permitted range.", field);
        return 0;
    }
    *value = (int32_t)number;
    return 1;
}

static int v8_charge(V8Reader *reader, size_t bytes)
{
    if (bytes > reader->allocation_left) {
        return v8_invalid("Radixor v8 decoded allocation budget exceeded.");
    }
    reader->allocation_left -= bytes;
    return 1;
}

static void *v8_calloc(V8Reader *reader, size_t count, size_t width)
{
    if (count > (SIZE_MAX - 32) / width || !v8_charge(reader, 32 + count * width)) {
        if (!PyErr_Occurred()) {
            v8_invalid("Radixor v8 allocation size overflow.");
        }
        return NULL;
    }
    void *result = PyMem_Calloc(count, width);
    if (!result) {
        PyErr_NoMemory();
    }
    return result;
}

static int v8_read_text(V8Reader *reader, V8Text *text)
{
    const int32_t maximum = reader->text_left < 16384 ? reader->text_left : 16384;
    if (!v8_int(reader, 0, maximum, &text->length, "text length")) {
        return 0;
    }
    reader->text_left -= text->length;
    text->bytes = v8_take(reader, (size_t)text->length * V8_UNITS_BYTES);
    return text->bytes != NULL;
}

static int v8_read_patch(V8Reader *reader, V8Patch *patch)
{
    if (!v8_read_text(reader, &patch->command)) {
        return 0;
    }
    const uint8_t *command = patch->command.bytes;
    const int32_t length = patch->command.length;
    if (length == 2 && v8_u16(command) == 'N' && v8_u16(command + 2) == 'a') {
        patch->command.length = 0;
        return 1;
    }
    if (length == 0 || (length & 1)) {
        return v8_invalid("Radixor v8 patch must contain complete opcode and operand pairs.");
    }
    int changes = 0;
    for (int32_t i = 0; i < length; i += 2) {
        const uint16_t opcode = v8_u16(command + 2 * i);
        const uint16_t operand = v8_u16(command + 2 * i + 2);
        switch (opcode) {
        case '-':
        case 'D': {
            if (operand < 'a') {
                return v8_invalid("Radixor v8 patch has an invalid count operand.");
            }
            const int32_t count = (int32_t)operand - 'a' + 1;
            patch->consumed += count;
            if (opcode == 'D') {
                patch->delta -= count;
                changes = 1;
            }
            break;
        }
        case 'I':
            patch->delta++;
            changes = 1;
            break;
        case 'R':
            patch->consumed++;
            changes = 1;
            break;
        default:
            return v8_invalid("Radixor v8 patch has an unsupported opcode.");
        }
    }
    /* A skip-only command still checks its minimum source length. */
    if (!changes) {
        patch->command.length = 0;
    }
    return 1;
}

static int v8_read_group(V8Reader *reader, V8Group *table, int32_t *members_left)
{
    const int32_t maximum = *members_left < V8_LENGTH_LIMIT ? *members_left : V8_LENGTH_LIMIT;
    if (!v8_int(reader, 1, V8_LENGTH_LIMIT + 1, &table->groups, "group count")
            || !v8_int(reader, -1, table->groups - 1, &table->fallback, "default group ID")
            || !v8_int(reader, 0, maximum, &table->count, "table member count")) {
        return 0;
    }
    if (table->groups > table->count + (table->fallback >= 0)) {
        return v8_invalid("Radixor v8 table declares more groups than represented.");
    }
    *members_left -= table->count;
    table->members = v8_take(reader, (size_t)table->count * V8_GROUP_MEMBER_BYTES);
    if (!table->members) {
        return 0;
    }
    /* Group IDs are dense; one reusable-sized bitset suffices to check their coverage. */
    uint8_t represented[(V8_LENGTH_LIMIT + 8) / 8];
    memset(represented, 0, ((size_t)table->groups + 7) / 8);
    int32_t present = 0;
    if (table->fallback >= 0) {
        represented[table->fallback / 8] |= (uint8_t)(1U << (table->fallback % 8));
        present++;
    }
    int32_t previous = -1;
    for (int32_t i = 0; i < table->count; i++) {
        const uint8_t *member = table->members + (size_t)i * V8_GROUP_MEMBER_BYTES;
        const int32_t unit = v8_u16(member);
        const uint32_t id = v8_u32(member + 2);
        if (unit <= previous || id >= (uint32_t)table->groups) {
            return v8_invalid("Radixor v8 group member order or group ID is invalid.");
        }
        previous = unit;
        const uint8_t bit = (uint8_t)(1U << (id % 8));
        if (!(represented[id / 8] & bit)) {
            represented[id / 8] |= bit;
            present++;
        }
    }
    return present == table->groups
        || v8_invalid("Radixor v8 table contains an unrepresented group.");
}

static int v8_read_action(V8Reader *reader, int32_t patch_count, int32_t *action)
{
    uint8_t tag;
    if (!v8_byte(reader, &tag)) {
        return 0;
    }
    if (tag == 2) {
        return v8_int(reader, 0, patch_count - 1, action, "action patch ID");
    }
    if (tag > 1) {
        return v8_invalid("Unsupported Radixor v8 action tag.");
    }
    if (!v8_int(reader, -1, -1, action, "action operand")) {
        return 0;
    }
    *action = tag == 0 ? V8_NO_ACTION : V8_ORIGINAL;
    return 1;
}

static int v8_read_nodes(V8Reader *reader, TrieV8Core *model, int32_t tables,
                         int32_t edges, int32_t patches)
{
    uint8_t *has_parent = v8_calloc(reader, (size_t)model->node_count, sizeof(*has_parent));
    if (!has_parent) {
        return 0;
    }
    int ok = 0;
    int32_t edge = 0;
    for (int32_t id = 0; id < model->node_count; id++) {
        V8Node *node = &model->nodes[id];
        if (!v8_int(reader, -1, tables - 1, &node->table, "node group table ID")
                || !v8_read_action(reader, patches, &node->end)
                || !v8_read_action(reader, patches, &node->early)) {
            goto done;
        }
        const int32_t groups = node->table < 0 ? 0 : model->tables[node->table].groups;
        if (groups > edges - edge) {
            v8_invalid("Radixor v8 node slots exceed the declared edge count.");
            goto done;
        }
        if (groups == 0 ? node->end == V8_NO_ACTION && node->early == V8_NO_ACTION
                        : node->early != V8_NO_ACTION) {
            v8_invalid("Invalid Radixor v8 node actions for its child slots.");
            goto done;
        }
        node->child_start = edge;
        for (int32_t group = 0; group < groups; group++) {
            int32_t child;
            if (!v8_int(reader, 0, id - 1, &child, "child node ID")) {
                goto done;
            }
            model->children[edge++] = child;
            has_parent[child] = 1;
        }
    }
    if (edge != edges) {
        v8_invalid("Radixor v8 edge count does not match the node slots.");
        goto done;
    }
    /* Every parent has a greater ID, so only the root can terminate a parent chain. */
    for (int32_t node = 0; node < model->node_count - 1; node++) {
        if (!has_parent[node]) {
            v8_invalid("Radixor v8 graph contains a node unreachable from the root.");
            goto done;
        }
    }
    ok = 1;
done:
    PyMem_Free(has_parent);
    return ok;
}

static int v8_read_class(V8Reader *reader, V8Class *group)
{
    if (reader->classes_left == 0) {
        return v8_invalid("Radixor v8 filter class budget exceeded.");
    }
    reader->classes_left--;
    if (!v8_byte(reader, &group->negated)) {
        return 0;
    }
    if (group->negated > 1) {
        return v8_invalid("Invalid Radixor v8 filter class negation.");
    }
    const int32_t maximum = reader->class_members_left < V8_LENGTH_LIMIT
        ? reader->class_members_left : V8_LENGTH_LIMIT;
    if (!v8_int(reader, 0, maximum, &group->count, "filter class member count")) {
        return 0;
    }
    reader->class_members_left -= group->count;
    group->members = v8_take(reader, (size_t)group->count * V8_UNITS_BYTES);
    if (!group->members) {
        return 0;
    }
    int32_t previous = -1;
    for (int32_t i = 0; i < group->count; i++) {
        const int32_t current = v8_u16(group->members + (size_t)i * V8_UNITS_BYTES);
        if (current <= previous) {
            return v8_invalid("Radixor v8 filter class members are not strictly increasing.");
        }
        previous = current;
    }
    return 1;
}

static int v8_read_context(V8Reader *reader, V8Context *context, int restart_left)
{
    if (!v8_byte(reader, &context->tag)) {
        return 0;
    }
    if (context->tag > (restart_left ? 2 : 3)) {
        return v8_invalid("Unsupported Radixor v8 filter context tag.");
    }
    return context->tag < 2 || v8_read_class(reader, &context->characters);
}

static int v8_read_rule(V8Reader *reader, V8Rule *rule, int restart)
{
    if (!v8_read_context(reader, &rule->left, restart)
            || !v8_int(reader, 1, reader->classes_left, &rule->width, "rule pattern length")) {
        return 0;
    }
    if ((uint64_t)rule->width * 5 + 5 > (uint64_t)(reader->end - reader->cursor)) {
        return v8_invalid("Truncated Radixor v8 filter pattern.");
    }
    rule->pattern = v8_calloc(reader, (size_t)rule->width, sizeof(*rule->pattern));
    if (!rule->pattern) {
        return 0;
    }
    for (int32_t i = 0; i < rule->width; i++) {
        if (!v8_read_class(reader, &rule->pattern[i])) {
            return 0;
        }
    }
    return v8_read_context(reader, &rule->right, 0) && v8_read_text(reader, &rule->replacement);
}

static int v8_read_pass(V8Reader *reader, V8Pass *pass)
{
    uint8_t mode;
    if (!v8_byte(reader, &mode)) {
        return 0;
    }
    if (mode > 1) {
        return v8_invalid("Invalid Radixor v8 filter mode.");
    }
    if (!v8_int(reader, 0, INT32_MAX, &pass->minimum_length, "filter minimum input length")
            || !v8_int(reader, mode, mode ? 1000000 : 0, &pass->rewrite_limit, "filter rewrite limit")
            || !v8_int(reader, 1, reader->rules_left, &pass->count, "filter rule count")) {
        return 0;
    }
    reader->rules_left -= pass->count;
    if ((uint64_t)pass->count * 15 > (uint64_t)(reader->end - reader->cursor)) {
        return v8_invalid("Truncated Radixor v8 filter rules.");
    }
    pass->rules = v8_calloc(reader, (size_t)pass->count, sizeof(*pass->rules));
    if (!pass->rules) {
        return 0;
    }
    for (int32_t i = 0; i < pass->count; i++) {
        if (!v8_read_rule(reader, &pass->rules[i], mode)) {
            return 0;
        }
    }
    return 1;
}

static int v8_read_filter(V8Reader *reader, V8Filter *filter)
{
    if (!v8_int(reader, 0, reader->passes_left, &filter->count, "filter pass count")) {
        return 0;
    }
    reader->passes_left -= filter->count;
    if (filter->count == 0) {
        return 1;
    }
    filter->passes = v8_calloc(reader, (size_t)filter->count, sizeof(*filter->passes));
    if (!filter->passes) {
        return 0;
    }
    for (int32_t i = 0; i < filter->count; i++) {
        if (!v8_read_pass(reader, &filter->passes[i])) {
            return 0;
        }
    }
    return 1;
}

static PyObject *v8_metadata(V8Reader *reader, const TrieV8Core *model, int32_t q, int32_t flags,
                            int32_t edges, int32_t tables, int32_t members, int32_t patches,
                            const uint8_t *grammar, V8Text revision, V8Text compiler)
{
    if (!v8_charge(reader, 1024 + (size_t)(revision.length + compiler.length) * 4)) {
        return NULL;
    }
    const char hex[] = "0123456789abcdef";
    char digest[65];
    for (int i = 0; i < 32; i++) {
        digest[2 * i] = hex[grammar[i] >> 4];
        digest[2 * i + 1] = hex[grammar[i] & 15];
    }
    digest[64] = '\0';
    int order = 1;
    PyObject *source_text = PyUnicode_DecodeUTF16((const char *)revision.bytes,
                                                 2 * revision.length, "surrogatepass", &order);
    if (!source_text) {
        return NULL;
    }
    order = 1;
    PyObject *compiler_text = PyUnicode_DecodeUTF16((const char *)compiler.bytes,
                                                   2 * compiler.length, "surrogatepass", &order);
    if (!compiler_text) {
        Py_DECREF(source_text);
        return NULL;
    }
    PyObject *metadata = Py_BuildValue("(iiiiOiiiiisOO)", (int)q, (int)model->max_length,
        (int)model->key_cap, (int)model->output_cap, flags ? Py_True : Py_False, (int)model->node_count,
        (int)edges, (int)tables, (int)members, (int)patches, digest, source_text, compiler_text);
    Py_DECREF(compiler_text);
    Py_DECREF(source_text);
    return metadata;
}

static int v8_read_payload(V8Reader *reader, TrieV8Core *model)
{
    const uint8_t *header = v8_take(reader, 12);
    if (!header) {
        return 0;
    }
    if (memcmp(header, "EGTR", 4) != 0 || v8_u32(header + 4) != 8
            || memcmp(header + 8, "RXS8", 4) != 0) {
        return v8_invalid("Unsupported Radixor v8 payload magic, version or layout.");
    }
    int32_t flags, q, reserved, edges, tables, members, patches;
    if (!v8_int(reader, 0, 1, &flags, "feature flags")
            || !v8_int(reader, 0, INT32_MAX, &q, "loop cap")
            || !v8_int(reader, 0, 4096, &model->max_length, "original input length")
            || !v8_int(reader, model->max_length, V8_LENGTH_LIMIT, &model->key_cap, "key length cap")
            || !v8_int(reader, model->max_length, V8_LENGTH_LIMIT, &model->output_cap, "output length cap")
            || !v8_int(reader, 0, 0, &reserved, "normalization mode")
            || !v8_int(reader, 0, 0, &reserved, "traversal mode")
            || !v8_int(reader, 1, 2000000, &model->node_count, "node count")
            || !v8_int(reader, 0, 12000000, &edges, "edge count")
            || !v8_int(reader, 0, 1000000, &tables, "group table count")
            || !v8_int(reader, 0, 8000000, &members, "group member count")
            || !v8_int(reader, 0, 2000000, &patches, "patch count")) {
        return 0;
    }
    const uint8_t *grammar = v8_take(reader, 32);
    V8Text revision, compiler;
    if (!grammar || !v8_read_text(reader, &revision) || !v8_read_text(reader, &compiler)) {
        return 0;
    }
    const uint64_t minimum = (uint64_t)patches * 8 + (uint64_t)tables * 12 + (uint64_t)members * 6
        + (uint64_t)model->node_count * 14 + (uint64_t)edges * 4 + (flags ? 8 : 0);
    if (minimum > (uint64_t)(reader->end - reader->cursor)) {
        return v8_invalid("Radixor v8 payload is too short for the declared sections.");
    }
    if (patches != 0) {
        model->patches = v8_calloc(reader, (size_t)patches, sizeof(*model->patches));
        if (!model->patches) {
            return 0;
        }
        for (int32_t i = 0; i < patches; i++) {
            if (!v8_read_patch(reader, &model->patches[i])) {
                return 0;
            }
        }
    }
    if (tables != 0) {
        model->tables = v8_calloc(reader, (size_t)tables, sizeof(*model->tables));
        if (!model->tables) {
            return 0;
        }
        int32_t members_left = members;
        for (int32_t i = 0; i < tables; i++) {
            if (!v8_read_group(reader, &model->tables[i], &members_left)) {
                return 0;
            }
        }
        if (members_left != 0) {
            return v8_invalid("Radixor v8 group member count does not match the tables.");
        }
    } else if (members != 0) {
        return v8_invalid("Radixor v8 group members require a table.");
    }
    model->nodes = v8_calloc(reader, (size_t)model->node_count, sizeof(*model->nodes));
    if (!model->nodes) {
        return 0;
    }
    if (edges != 0) {
        model->children = v8_calloc(reader, (size_t)edges, sizeof(*model->children));
        if (!model->children) {
            return 0;
        }
    }
    if (!v8_read_nodes(reader, model, tables, edges, patches)) {
        return 0;
    }
    if (flags) {
        if (!v8_read_filter(reader, &model->input) || !v8_read_filter(reader, &model->output)) {
            return 0;
        }
        if (model->input.count == 0 && model->output.count == 0) {
            return v8_invalid("Radixor v8 filter feature requires at least one pass.");
        }
    }
    if (reader->cursor != reader->end) {
        return v8_invalid("Trailing data in the Radixor v8 payload.");
    }
    model->metadata = v8_metadata(reader, model, q, flags, edges, tables, members, patches,
                                  grammar, revision, compiler);
    return model->metadata != NULL;
}

static void v8_free_filter(V8Filter *filter)
{
    if (!filter->passes) {
        return;
    }
    for (int32_t i = 0; i < filter->count; i++) {
        V8Pass *pass = &filter->passes[i];
        if (pass->rules) {
            for (int32_t j = 0; j < pass->count; j++) {
                PyMem_Free(pass->rules[j].pattern);
            }
            PyMem_Free(pass->rules);
        }
    }
    PyMem_Free(filter->passes);
}

static void v8_dealloc(TrieV8Core *model)
{
    PyTypeObject *type = Py_TYPE(model);
    v8_free_filter(&model->output);
    v8_free_filter(&model->input);
    PyMem_Free(model->children);
    PyMem_Free(model->nodes);
    PyMem_Free(model->tables);
    PyMem_Free(model->patches);
    Py_XDECREF(model->metadata);
    Py_XDECREF(model->payload);
    type->tp_free((PyObject *)model);
    Py_DECREF(type);
}

static PyObject *v8_new(PyTypeObject *type, PyObject *args, PyObject *kwargs)
{
    const char *keywords[] = {"payload", NULL};
    PyObject *payload;
    if (!PyArg_ParseTupleAndKeywords(args, kwargs, "O!:TrieV8Core", (char **)keywords,
                                     &PyBytes_Type, &payload)) {
        return NULL;
    }
    if (!PyBytes_CheckExact(payload)) {
        /* The model retains the payload without keeping any Python reference cycles. */
        PyErr_SetString(PyExc_TypeError, "TrieV8Core requires an exact bytes payload.");
        return NULL;
    }
    const size_t size = (size_t)PyBytes_GET_SIZE(payload);
    if (size > V8_BODY_LIMIT) {
        v8_invalid("Radixor v8 payload exceeds 128 MiB including its fingerprint.");
        return NULL;
    }
    TrieV8Core *model = (TrieV8Core *)type->tp_alloc(type, 0);
    if (!model) {
        return NULL;
    }
    const uint8_t *bytes = (const uint8_t *)PyBytes_AS_STRING(payload);
    V8Reader reader = {
        .cursor = bytes,
        .end = bytes + size,
        .allocation_left = V8_ALLOCATION_LIMIT,
        .text_left = 8000000,
        .passes_left = 128,
        .rules_left = 65536,
        .classes_left = 1000000,
        .class_members_left = 8000000,
    };
    model->payload = Py_NewRef(payload);
    if (!v8_read_payload(&reader, model)) {
        Py_DECREF(model);
        return NULL;
    }
    return (PyObject *)model;
}

typedef struct {
    uint8_t *bytes;
    int32_t capacity;
    uint8_t local[V8_INLINE_UNITS * V8_UNITS_BYTES];
} V8Buffer;

static void v8_buffer_init(V8Buffer *buffer)
{
    buffer->bytes = buffer->local;
    buffer->capacity = V8_INLINE_UNITS;
}

static void v8_buffer_release(V8Buffer *buffer)
{
    if (buffer->bytes != buffer->local) {
        PyMem_Free(buffer->bytes);
    }
}

static int v8_buffer_reserve(V8Buffer *buffer, int32_t length, int32_t cap)
{
    if (length > cap) {
        return v8_fail_stem("Radixor v8 output exceeded its compiled length cap.");
    }
    if (length <= buffer->capacity) {
        return 1;
    }
    int32_t grown = buffer->capacity * 2;
    if (grown < length) {
        grown = length;
    }
    if (grown > cap) {
        grown = cap;
    }
    const size_t bytes = (size_t)grown * V8_UNITS_BYTES;
    uint8_t *next;
    if (buffer->bytes == buffer->local) {
        next = PyMem_Malloc(bytes);
        if (next) {
            memcpy(next, buffer->local, sizeof(buffer->local));
        }
    } else {
        next = PyMem_Realloc(buffer->bytes, bytes);
    }
    if (!next) {
        PyErr_NoMemory();
        return 0;
    }
    buffer->bytes = next;
    buffer->capacity = grown;
    return 1;
}

static V8Buffer *v8_available_scratch(V8Buffer scratch[2], V8Text input)
{
    return input.bytes == scratch[0].bytes ? &scratch[1] : &scratch[0];
}

static int32_t v8_find_group(const V8Group *table, uint16_t unit)
{
    int32_t low = 0;
    int32_t high = table->count;
    while (low < high) {
        const int32_t middle = low + (high - low) / 2;
        const uint8_t *member = table->members + (size_t)middle * V8_GROUP_MEMBER_BYTES;
        const uint16_t label = v8_u16(member);
        if (unit == label) {
            return (int32_t)v8_u32(member + 2);
        }
        if (unit < label) {
            high = middle;
        } else {
            low = middle + 1;
        }
    }
    return table->fallback;
}

static int32_t v8_action(const TrieV8Core *model, V8Text key)
{
    int32_t node_id = model->node_count - 1;
    int32_t remaining = key.length;
    for (;;) {
        const V8Node *node = &model->nodes[node_id];
        if (node->early != V8_NO_ACTION) {
            return node->early;
        }
        if (remaining == 0) {
            return node->end;
        }
        if (node->table < 0) {
            return V8_NO_ACTION;
        }
        const uint16_t unit = v8_u16(key.bytes + (size_t)--remaining * V8_UNITS_BYTES);
        const int32_t group = v8_find_group(&model->tables[node->table], unit);
        if (group < 0) {
            return V8_NO_ACTION;
        }
        node_id = model->children[node->child_start + group];
    }
}

static int v8_apply_patch(const V8Patch *patch, V8Text *key, int32_t cap, V8Buffer *buffer)
{
    const int64_t length = (int64_t)key->length + patch->delta;
    if (patch->consumed > key->length || length > cap) {
        return v8_fail_stem("Radixor v8 patch cannot be applied within the compiled bounds.");
    }
    if (patch->command.length == 0) {
        return 1;
    }
    if (length == 0 || (patch->command.length == 2 && v8_u16(patch->command.bytes) == 'D')) {
        key->length = (int32_t)length;
        return 1;
    }
    if (!v8_buffer_reserve(buffer, (int32_t)length, cap)) {
        return 0;
    }
    int32_t source = key->length;
    int32_t dest = (int32_t)length;
    for (int32_t i = 0; i < patch->command.length; i += 2) {
        const uint8_t *pair = patch->command.bytes + (size_t)i * V8_UNITS_BYTES;
        const uint16_t opcode = v8_u16(pair);
        if (opcode == '-' || opcode == 'D') {
            const int32_t count = (int32_t)v8_u16(pair + 2) - 'a' + 1;
            source -= count;
            if (opcode == '-') {
                dest -= count;
                memcpy(buffer->bytes + (size_t)dest * V8_UNITS_BYTES,
                       key->bytes + (size_t)source * V8_UNITS_BYTES, (size_t)count * V8_UNITS_BYTES);
            }
        } else {
            if (opcode == 'R') {
                source--;
            }
            dest--;
            memcpy(buffer->bytes + (size_t)dest * V8_UNITS_BYTES, pair + 2, V8_UNITS_BYTES);
        }
    }
    memcpy(buffer->bytes, key->bytes, (size_t)source * V8_UNITS_BYTES);
    key->bytes = buffer->bytes;
    key->length = (int32_t)length;
    return 1;
}

static int v8_class_matches(const V8Class *group, uint16_t unit)
{
    int32_t low = 0;
    int32_t high = group->count;
    while (low < high) {
        const int32_t middle = low + (high - low) / 2;
        const uint16_t candidate = v8_u16(group->members + (size_t)middle * V8_UNITS_BYTES);
        if (unit == candidate) {
            return !group->negated;
        }
        if (unit < candidate) {
            high = middle;
        } else {
            low = middle + 1;
        }
    }
    return group->negated;
}

static int v8_context_matches(const V8Context *context, int boundary, uint16_t unit)
{
    if (context->tag == 0) {
        return 1;
    }
    if (boundary) {
        return context->tag == 1 || context->tag == 3;
    }
    return context->tag != 1 && v8_class_matches(&context->characters, unit);
}

static int v8_rule_matches(const V8Rule *rule, V8Text input, int32_t start)
{
    if (rule->width > input.length - start) {
        return 0;
    }
    for (int32_t i = 0; i < rule->width; i++) {
        const uint16_t unit = v8_u16(input.bytes + (size_t)(start + i) * V8_UNITS_BYTES);
        if (!v8_class_matches(&rule->pattern[i], unit)) {
            return 0;
        }
    }
    const int32_t next = start + rule->width;
    const int end = next == input.length;
    const uint16_t right = end ? 0 : v8_u16(input.bytes + (size_t)next * V8_UNITS_BYTES);
    return v8_context_matches(&rule->right, end, right);
}

static int v8_stream_pass(const V8Pass *pass, V8Text *word, int32_t cap, V8Buffer *buffer)
{
    int started = 0;
    int32_t written = 0;
    for (int32_t offset = 0; offset < word->length;) {
        const uint8_t *current_unit = word->bytes + (size_t)offset * V8_UNITS_BYTES;
        const uint8_t *prior_output = started ? buffer->bytes : word->bytes;
        const uint16_t left = written == 0 ? 0
            : v8_u16(prior_output + (size_t)(written - 1) * V8_UNITS_BYTES);
        const uint8_t *replacement = current_unit;
        int32_t consumed = 1;
        int32_t emitted = 1;
        for (int32_t i = 0; i < pass->count; i++) {
            const V8Rule *rule = &pass->rules[i];
            if (v8_context_matches(&rule->left, offset == 0, left) && v8_rule_matches(rule, *word, offset)) {
                consumed = rule->width;
                emitted = rule->replacement.length;
                replacement = rule->replacement.bytes;
                break;
            }
        }
        const int32_t length = written + emitted;
        if (length > cap) {
            return v8_fail_stem("Radixor v8 streaming filter exceeded its compiled length cap.");
        }
        if (started || consumed != emitted
                || (replacement != current_unit && memcmp(replacement, current_unit,
                                                           (size_t)consumed * V8_UNITS_BYTES) != 0)) {
            if (!v8_buffer_reserve(buffer, length, cap)) {
                return 0;
            }
            if (!started) {
                memcpy(buffer->bytes, word->bytes, (size_t)written * V8_UNITS_BYTES);
                started = 1;
            }
            memcpy(buffer->bytes + (size_t)written * V8_UNITS_BYTES, replacement,
                   (size_t)emitted * V8_UNITS_BYTES);
        }
        offset += consumed;
        written = length;
    }
    if (started) {
        word->bytes = buffer->bytes;
        word->length = written;
    }
    return 1;
}

static int v8_restart_pass(const V8Pass *pass, V8Text *word, int32_t cap, V8Buffer *buffer)
{
    V8Text current = *word;
    int started = 0;
    int32_t rewrites = pass->rewrite_limit;
    for (int32_t offset = 0; offset < current.length;) {
        const uint16_t unit = v8_u16(current.bytes + (size_t)offset * V8_UNITS_BYTES);
        const V8Rule *matched = NULL;
        int32_t start = offset;
        for (int32_t i = 0; i < pass->count; i++) {
            const V8Rule *rule = &pass->rules[i];
            const int after_left_unit = rule->left.tag == 2;
            if (v8_context_matches(&rule->left, offset == 0 && !after_left_unit, unit)
                    && v8_rule_matches(rule, current, offset + after_left_unit)) {
                start = offset + after_left_unit;
                matched = rule;
                break;
            }
        }
        if (!matched) {
            offset++;
            continue;
        }
        if (rewrites == 0) {
            return v8_fail_stem("Radixor v8 restart filter exceeded its rewrite limit.");
        }
        rewrites--;
        const int32_t replacement = matched->replacement.length;
        const int32_t length = current.length - matched->width + replacement;
        const int32_t needed = !started && current.length > length ? current.length : length;
        if (!v8_buffer_reserve(buffer, needed, cap)) {
            return 0;
        }
        if (!started) {
            memcpy(buffer->bytes, current.bytes, (size_t)current.length * V8_UNITS_BYTES);
            started = 1;
        }
        uint8_t *at = buffer->bytes + (size_t)start * V8_UNITS_BYTES;
        const int32_t tail = current.length - start - matched->width;
        memmove(at + (size_t)replacement * V8_UNITS_BYTES, at + (size_t)matched->width * V8_UNITS_BYTES,
                (size_t)tail * V8_UNITS_BYTES);
        memcpy(at, matched->replacement.bytes, (size_t)replacement * V8_UNITS_BYTES);
        current.bytes = buffer->bytes;
        current.length = length;
    }
    *word = current;
    return 1;
}

static int v8_apply_filter(const V8Filter *filter, V8Text *word, int32_t cap, V8Buffer scratch[2])
{
    if (word->length > cap) {
        return v8_fail_stem("Radixor v8 filter input exceeds its compiled length cap.");
    }
    for (int32_t i = 0; i < filter->count; i++) {
        const V8Pass *pass = &filter->passes[i];
        if (word->length < pass->minimum_length) {
            continue;
        }
        V8Buffer *buffer = v8_available_scratch(scratch, *word);
        const int ok = pass->rewrite_limit == 0 ? v8_stream_pass(pass, word, cap, buffer)
                                               : v8_restart_pass(pass, word, cap, buffer);
        if (!ok) {
            return 0;
        }
    }
    return 1;
}

static PyObject *v8_stem_units(TrieV8Core *model, PyObject *text)
{
    if (!PyBytes_Check(text)) {
        PyErr_SetString(PyExc_TypeError, "stem_units requires UTF-16BE bytes.");
        return NULL;
    }
    const Py_ssize_t size = PyBytes_GET_SIZE(text);
    if ((size & 1) != 0 || size / V8_UNITS_BYTES > model->max_length) {
        v8_invalid("Radixor v8 input must contain complete UTF-16 units within the compiled length bound.");
        return NULL;
    }
    const V8Text original = {(const uint8_t *)PyBytes_AS_STRING(text), (int32_t)(size / V8_UNITS_BYTES)};
    V8Text key = original;
    V8Buffer scratch[2];
    v8_buffer_init(&scratch[0]);
    v8_buffer_init(&scratch[1]);
    PyObject *result = NULL;
    if (model->input.count && !v8_apply_filter(&model->input, &key, model->key_cap, scratch)) {
        goto done;
    }
    const int32_t action = v8_action(model, key);
    if (action == V8_ORIGINAL) {
        result = Py_NewRef(text);
        goto done;
    }
    if (action == V8_NO_ACTION) {
        v8_fail_stem("Radixor v8 graph has no action for the trie key.");
        goto done;
    }
    if (!v8_apply_patch(&model->patches[action], &key, model->output_cap,
                        v8_available_scratch(scratch, key))
            || (model->output.count && !v8_apply_filter(&model->output, &key, model->output_cap, scratch))) {
        goto done;
    }
    if (key.length == 0 || (key.bytes == original.bytes && key.length == original.length)) {
        result = Py_NewRef(text);
    } else {
        result = PyBytes_FromStringAndSize((const char *)key.bytes, (Py_ssize_t)key.length * V8_UNITS_BYTES);
    }
done:
    v8_buffer_release(&scratch[1]);
    v8_buffer_release(&scratch[0]);
    return result;
}

static PyObject *v8_get_metadata(TrieV8Core *model, PyObject *unused)
{
    (void)unused;
    return Py_NewRef(model->metadata);
}

static PyMethodDef v8_methods[] = {
    {"metadata", (PyCFunction)v8_get_metadata, METH_NOARGS,
     PyDoc_STR("Return the immutable tuple of validated artifact metadata.")},
    {"stem_units", (PyCFunction)v8_stem_units, METH_O,
     PyDoc_STR("Stem UTF-16BE bytes within the compiled bound and return UTF-16BE bytes.")},
    {NULL, NULL, 0, NULL},
};

/* Registers the privately exported TrieV8Core type on the extension module.
 * Returns zero on success or -1 with a Python exception. The module owns a
 * successful registration; models keep the validated payload alive themselves.
 */
int radixor_add_trie_v8_core(PyObject *module)
{
    PyType_Slot slots[] = {
        {Py_tp_doc, PyDoc_STR("Native stemmer for one uncompressed authenticated v8 payload.")},
        {Py_tp_new, v8_new},
        {Py_tp_dealloc, v8_dealloc},
        {Py_tp_methods, v8_methods},
        {0, NULL},
    };
    PyType_Spec spec = {
        .name = "radixor_c._radixor_c.TrieV8Core",
        .basicsize = sizeof(TrieV8Core),
        .itemsize = 0,
        .flags = Py_TPFLAGS_DEFAULT | Py_TPFLAGS_IMMUTABLETYPE,
        .slots = slots,
    };
    PyObject *type = PyType_FromSpec(&spec);
    if (!type) {
        return -1;
    }
    const int result = PyModule_AddObjectRef(module, "TrieV8Core", type);
    Py_DECREF(type);
    return result;
}
