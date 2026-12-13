// Copyright (C) 2026, Leo Galambos
// All rights reserved.
//
// Redistribution and use in source and binary forms, with or without
// modification, are permitted provided that the following conditions are met:
//
// 1. Redistributions of source code must retain the above copyright notice,
//    this list of conditions and the following disclaimer.
//
// 2. Redistributions in binary form must reproduce the above copyright notice,
//    this list of conditions and the following disclaimer in the documentation
//    and/or other materials provided with the distribution.
//
// 3. Neither the name of the copyright holder nor the names of its contributors
//    may be used to endorse or promote products derived from this software
//    without specific prior written permission.
//
// THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
// AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
// IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
// ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE
// LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR
// CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF
// SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS
// INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN
// CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE)
// ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE
// POSSIBILITY OF SUCH DAMAGE.
//! Validated v8 graph and rewrite evaluation on raw UTF-16 code units.

use std::borrow::Cow;
use std::fmt::Write as _;

use pyo3::exceptions::{PyMemoryError, PyRuntimeError, PyValueError};
use pyo3::prelude::*;
use pyo3::types::{PyBytes, PyTuple};

const NONE: i32 = -1;
const ORIGINAL: i32 = -2;
const MAX_PAYLOAD_BYTES: usize = 128 << 20;
const MAX_MODEL_BYTES: usize = 512 << 20;
const CODE_UNITS: usize = 1 << 16;
const ALLOCATION_FAILURE: &str = "Unable to allocate Radixor v8 buffers";
const INSERT: u16 = b'I' as u16;
const REPLACE: u16 = b'R' as u16;
const SKIP: u16 = b'-' as u16;
const DELETE: u16 = b'D' as u16;
type Checked<T> = Result<T, &'static str>;

fn reserved<T>(capacity: usize) -> Checked<Vec<T>> {
    let mut buffer = Vec::new();
    buffer.try_reserve_exact(capacity).map_err(|_| ALLOCATION_FAILURE)?;
    Ok(buffer)
}

fn reserve<T>(buffer: &mut Vec<T>, additional: usize) -> Checked<()> {
    buffer.try_reserve(additional).map_err(|_| ALLOCATION_FAILURE)
}

fn as_python_error(error: &'static str, execution: bool) -> PyErr {
    if error == ALLOCATION_FAILURE {
        PyMemoryError::new_err(error)
    } else if execution {
        PyRuntimeError::new_err(error)
    } else {
        PyValueError::new_err(error)
    }
}

struct Reader<'a> {
    remaining: &'a [u8],
    budget: usize,
    text: usize,
    passes: usize,
    rules: usize,
    classes: usize,
    class_members: usize,
}

impl<'a> Reader<'a> {
    fn new(payload: &'a [u8]) -> Self {
        Self {
            remaining: payload,
            budget: MAX_MODEL_BYTES,
            text: 8_000_000,
            passes: 128,
            rules: 65_536,
            classes: 1_000_000,
            class_members: 8_000_000,
        }
    }

    fn take(&mut self, size: usize) -> Checked<&'a [u8]> {
        if size > self.remaining.len() {
            return Err("Truncated Radixor v8 payload");
        }
        let (part, remaining) = self.remaining.split_at(size);
        self.remaining = remaining;
        Ok(part)
    }

    fn u8(&mut self) -> Checked<u8> {
        Ok(self.take(1)?[0])
    }

    fn u16(&mut self) -> Checked<u16> {
        Ok(u16::from_be_bytes(self.take(2)?.try_into().unwrap()))
    }

    fn i32(&mut self, min: i32, max: i32) -> Checked<i32> {
        let value = i32::from_be_bytes(self.take(4)?.try_into().unwrap());
        if value < min || value > max {
            return Err("Radixor v8 field out of range");
        }
        Ok(value)
    }

    fn size(&mut self, max: usize) -> Checked<usize> {
        Ok(self.i32(0, max as i32)? as usize)
    }

    fn boolean(&mut self) -> Checked<bool> {
        match self.u8()? {
            0 => Ok(false),
            1 => Ok(true),
            _ => Err("Invalid Radixor v8 boolean"),
        }
    }

    fn charge(&mut self, bytes: usize) -> Checked<()> {
        self.budget = self.budget.checked_sub(bytes).ok_or("Radixor v8 allocation limit exceeded")?;
        Ok(())
    }

    fn require_records(&self, count: usize, minimum_width: usize) -> Checked<()> {
        if count > self.remaining.len() / minimum_width {
            return Err("Truncated Radixor v8 record array");
        }
        Ok(())
    }

    fn text(&mut self) -> Checked<Vec<u16>> {
        let size = self.size(self.text.min(16_384))?;
        self.text -= size;
        self.charge(128 + 4 * size)?;
        decode_units(self.take(2 * size)?)
    }

    fn action(&mut self, patches: usize) -> Checked<i32> {
        match self.u8()? {
            tag @ (0 | 1) => {
                self.i32(-1, -1)?;
                Ok(if tag == 0 { NONE } else { ORIGINAL })
            }
            2 => self.i32(0, patches as i32 - 1),
            _ => Err("Invalid Radixor v8 action tag"),
        }
    }

    fn group(&mut self, remaining: &mut usize) -> Checked<Group> {
        let count = self.i32(1, CODE_UNITS as i32 + 1)? as usize;
        let default = self.i32(-1, count as i32 - 1)?;
        let size = self.size((*remaining).min(CODE_UNITS))?;
        if count > size + usize::from(default >= 0) {
            return Err("Radixor v8 group has no representative");
        }
        *remaining -= size;
        self.require_records(size, 6)?;
        self.charge(192 + count + size * 8)?;
        let mut represented = reserved(count)?;
        represented.resize(count, false);
        if default >= 0 {
            represented[default as usize] = true;
        }
        let mut members = reserved(size)?;
        for _ in 0..size {
            let unit = self.u16()?;
            if members.last().is_some_and(|(previous, _)| unit <= *previous) {
                return Err("Unordered Radixor v8 group members");
            }
            let group = self.i32(0, count as i32 - 1)?;
            represented[group as usize] = true;
            members.push((unit, group));
        }
        if represented.contains(&false) {
            return Err("Radixor v8 group has no representative");
        }
        Ok(Group { count, default, members })
    }

    fn character_class(&mut self) -> Checked<CharacterClass> {
        self.classes = self.classes.checked_sub(1).ok_or("Radixor v8 class limit exceeded")?;
        let negated = self.boolean()?;
        let size = self.size(self.class_members.min(CODE_UNITS))?;
        self.class_members -= size;
        self.charge(96 + size * 2)?;
        let units = decode_units(self.take(2 * size)?)?;
        if units.windows(2).any(|pair| pair[0] >= pair[1]) {
            return Err("Unordered Radixor v8 class members");
        }
        Ok(CharacterClass { negated, units })
    }

    fn context(&mut self, restart_left: bool) -> Checked<Context> {
        self.charge(64)?;
        Ok(match self.u8()? {
            0 => Context::Any,
            1 => Context::Boundary,
            2 => Context::Class(self.character_class()?, false),
            3 if !restart_left => Context::Class(self.character_class()?, true),
            _ => return Err("Invalid Radixor v8 filter context"),
        })
    }

    fn filter(&mut self) -> Checked<Vec<Pass>> {
        let count = self.size(self.passes)?;
        self.passes -= count;
        self.require_records(count, 13)?;
        self.charge(96 + count * 8)?;
        let mut passes = reserved(count)?;
        for _ in 0..count {
            let restart = self.boolean()?;
            let minimum = self.size(i32::MAX as usize)?;
            let limit = if restart { self.i32(1, 1_000_000)? } else { self.i32(0, 0)? };
            let count = self.i32(1, self.rules as i32)? as usize;
            self.rules -= count;
            self.require_records(count, 15)?;
            self.charge(96 + count * 8)?;
            let mut rules = reserved(count)?;
            for _ in 0..count {
                self.charge(64)?;
                let left = self.context(restart)?;
                let size = self.i32(1, self.classes as i32)? as usize;
                self.require_records(size, 5)?;
                self.charge(32 + size * 32)?;
                let mut pattern = reserved(size)?;
                for _ in 0..size {
                    pattern.push(self.character_class()?);
                }
                let right = self.context(false)?;
                let replacement = self.text()?;
                rules.push(Rule { left, pattern, right, replacement });
            }
            passes.push(Pass { minimum, limit: limit as usize, rules });
        }
        Ok(passes)
    }
}

fn decode_units(encoded: &[u8]) -> Checked<Vec<u16>> {
    let mut units = reserved(encoded.len() / 2)?;
    units.extend(encoded.chunks_exact(2).map(|pair| u16::from_be_bytes([pair[0], pair[1]])));
    Ok(units)
}

fn encode_units<'py>(py: Python<'py>, units: &[u16]) -> PyResult<Bound<'py, PyBytes>> {
    PyBytes::new_bound_with(py, units.len() * 2, |output| {
        for (pair, unit) in output.chunks_exact_mut(2).zip(units) {
            pair.copy_from_slice(&unit.to_be_bytes());
        }
        Ok(())
    })
}

struct Group {
    count: usize,
    default: i32,
    members: Vec<(u16, i32)>,
}

impl Group {
    fn find(&self, unit: u16) -> i32 {
        match self.members.binary_search_by_key(&unit, |&(value, _)| value) {
            Ok(slot) => self.members[slot].1,
            Err(_) => self.default,
        }
    }
}

struct Node {
    table: i32,
    first_child: usize,
    end: i32,
    early: i32,
}

struct Patch {
    code: Vec<u16>,
    consumed: usize,
    delta: i32,
}

impl Patch {
    fn compile(mut code: Vec<u16>) -> Checked<Self> {
        if code == [b'N' as u16, b'a' as u16] {
            code.clear();
            return Ok(Self { code, consumed: 0, delta: 0 });
        }
        if code.is_empty() || code.len() % 2 != 0 {
            return Err("Invalid Radixor v8 patch length");
        }
        let mut consumed = 0;
        let mut delta = 0;
        let mut changes = false;
        for pair in code.chunks_exact(2) {
            match pair[0] {
                INSERT => {
                    delta += 1;
                    changes = true;
                }
                REPLACE => {
                    consumed += 1;
                    changes = true;
                }
                op @ (SKIP | DELETE) if pair[1] >= u16::from(b'a') => {
                    let count = usize::from(pair[1] - u16::from(b'a')) + 1;
                    consumed += count;
                    if op == DELETE {
                        delta -= count as i32;
                        changes = true;
                    }
                }
                _ => return Err("Invalid Radixor v8 patch operation"),
            }
        }
        if !changes {
            code.clear();
        }
        Ok(Self { code, consumed, delta })
    }

    fn apply<'a>(&self, word: Cow<'a, [u16]>, cap: usize) -> Checked<Cow<'a, [u16]>> {
        let length = word.len() as i64 + i64::from(self.delta);
        if self.consumed > word.len() || length < 0 || length > cap as i64 {
            return Err("Radixor v8 patch exceeds compiled bounds");
        }
        if self.code.is_empty() {
            return Ok(word);
        }
        let mut result = reserved(length as usize)?;
        result.resize(length as usize, 0);
        let mut read = word.len();
        let mut write = result.len();
        for pair in self.code.chunks_exact(2) {
            match pair[0] {
                INSERT => {
                    write -= 1;
                    result[write] = pair[1];
                }
                REPLACE => {
                    read -= 1;
                    write -= 1;
                    result[write] = pair[1];
                }
                op => {
                    let count = usize::from(pair[1] - u16::from(b'a')) + 1;
                    read -= count;
                    if op == SKIP {
                        write -= count;
                        result[write..write + count].copy_from_slice(&word[read..read + count]);
                    }
                }
            }
        }
        result[..write].copy_from_slice(&word[..read]);
        Ok(Cow::Owned(result))
    }
}

struct CharacterClass {
    negated: bool,
    units: Vec<u16>,
}

impl CharacterClass {
    fn matches(&self, unit: u16) -> bool {
        self.units.binary_search(&unit).is_ok() != self.negated
    }
}

enum Context {
    Any,
    Boundary,
    Class(CharacterClass, bool),
}

impl Context {
    fn matches(&self, unit: u16, at_boundary: bool) -> bool {
        match self {
            Self::Any => true,
            Self::Boundary => at_boundary,
            Self::Class(class, boundary_matches) => {
                if at_boundary { *boundary_matches } else { class.matches(unit) }
            }
        }
    }
}

struct Rule {
    left: Context,
    pattern: Vec<CharacterClass>,
    right: Context,
    replacement: Vec<u16>,
}

impl Rule {
    fn matches(&self, input: &[u16], start: usize) -> bool {
        let end = start + self.pattern.len();
        let Some(units) = input.get(start..end) else {
            return false;
        };
        self.pattern.iter().zip(units).all(|(class, &unit)| class.matches(unit))
            && self.right.matches(input.get(end).copied().unwrap_or(0), end == input.len())
    }
}

struct Pass {
    minimum: usize,
    limit: usize,
    rules: Vec<Rule>,
}

fn check_length(length: usize, cap: usize) -> Checked<()> {
    if length > cap {
        return Err("Radixor v8 filter exceeds compiled length");
    }
    Ok(())
}

impl Pass {
    fn streaming<'a>(&self, input: Cow<'a, [u16]>, cap: usize) -> Checked<Cow<'a, [u16]>> {
        let mut result: Option<Vec<u16>> = None;
        let mut offset = 0;
        while offset < input.len() {
            let left = match &result {
                Some(output) => output.last().copied().unwrap_or(0),
                None if offset > 0 => input[offset - 1],
                None => 0,
            };
            let matched = self.rules.iter().find(|rule| {
                rule.left.matches(left, offset == 0) && rule.matches(&input, offset)
            });
            if let Some(rule) = matched {
                let next = offset + rule.pattern.len();
                if result.is_none() && input[offset..next] != rule.replacement[..] {
                    let mut output = reserved(cap.min(input.len() + 16))?;
                    output.extend_from_slice(&input[..offset]);
                    result = Some(output);
                }
                if let Some(output) = result.as_mut() {
                    check_length(output.len() + rule.replacement.len(), cap)?;
                    reserve(output, rule.replacement.len())?;
                    output.extend_from_slice(&rule.replacement);
                }
                offset = next;
            } else {
                if let Some(output) = result.as_mut() {
                    check_length(output.len() + 1, cap)?;
                    reserve(output, 1)?;
                    output.push(input[offset]);
                }
                offset += 1;
            }
        }
        Ok(match result {
            Some(buffer) if buffer != input.as_ref() => Cow::Owned(buffer),
            _ => input,
        })
    }

    fn restarting<'a>(&self, mut input: Cow<'a, [u16]>, cap: usize) -> Checked<Cow<'a, [u16]>> {
        let mut remaining = self.limit;
        let mut offset = 0;
        while offset < input.len() {
            let matched = self.rules.iter().find_map(|rule| {
                let (start, boundary) = match rule.left {
                    Context::Class(..) => (offset + 1, false),
                    Context::Boundary => (offset, offset == 0),
                    Context::Any => (offset, false),
                };
                (rule.left.matches(input[offset], boundary) && rule.matches(&input, start))
                    .then_some((rule, start))
            });
            let Some((rule, start)) = matched else {
                offset += 1;
                continue;
            };
            remaining = remaining.checked_sub(1).ok_or("Radixor v8 restart rewrite limit exceeded")?;
            let end = start + rule.pattern.len();
            let after = start + rule.replacement.len();
            let old_len = input.len();
            let new_len = old_len - end + after;
            check_length(new_len, cap)?;
            if let Cow::Borrowed(word) = input {
                let mut buffer = reserved(old_len.max(new_len))?;
                buffer.extend_from_slice(word);
                input = Cow::Owned(buffer);
            }
            let buffer = input.to_mut();
            if new_len > old_len {
                reserve(buffer, new_len - old_len)?;
                buffer.resize(new_len, 0);
            }
            buffer.copy_within(end..old_len, after);
            buffer.truncate(new_len);
            buffer[start..after].copy_from_slice(&rule.replacement);
        }
        Ok(input)
    }
}

fn apply_filter<'a>(passes: &[Pass], mut input: Cow<'a, [u16]>, cap: usize) -> Checked<Cow<'a, [u16]>> {
    check_length(input.len(), cap)?;
    for pass in passes {
        if input.len() >= pass.minimum {
            input = if pass.limit == 0 { pass.streaming(input, cap)? } else { pass.restarting(input, cap)? };
        }
    }
    Ok(input)
}

/// Validated native state behind the Python v8 trie loader.
#[pyclass(frozen, module = "radixor._radixor")]
pub(crate) struct TrieV8Core {
    loop_limit: usize,
    max_input: usize,
    key_cap: usize,
    output_cap: usize,
    filtered: bool,
    member_count: usize,
    grammar_digest: String,
    source_revision: Vec<u16>,
    compiler_revision: Vec<u16>,
    patches: Vec<Patch>,
    groups: Vec<Group>,
    nodes: Vec<Node>,
    children: Vec<u32>,
    input_filter: Vec<Pass>,
    output_filter: Vec<Pass>,
}

impl TrieV8Core {
    fn parse(payload: &[u8]) -> Checked<Self> {
        if payload.len() > MAX_PAYLOAD_BYTES - 32 {
            return Err("Radixor v8 payload exceeds size limit");
        }
        let mut reader = Reader::new(payload);
        if reader.take(12)? != b"EGTR\x00\x00\x00\x08RXS8" {
            return Err("Invalid Radixor v8 header");
        }
        let filtered = reader.i32(0, 1)? == 1;
        let loop_limit = reader.size(i32::MAX as usize)?;
        let max_input = reader.size(4096)?;
        let key_cap = reader.i32(max_input as i32, 65_536)? as usize;
        let output_cap = reader.i32(max_input as i32, 65_536)? as usize;
        reader.i32(0, 0)?;
        reader.i32(0, 0)?;
        let node_count = reader.i32(1, 2_000_000)? as usize;
        let edge_count = reader.size(12_000_000)?;
        let group_count = reader.size(1_000_000)?;
        let member_count = reader.size(8_000_000)?;
        let patch_count = reader.size(2_000_000)?;
        let mut grammar_digest = String::new();
        grammar_digest.try_reserve_exact(64).map_err(|_| ALLOCATION_FAILURE)?;
        for byte in reader.take(32)? {
            write!(&mut grammar_digest, "{byte:02x}").unwrap();
        }
        let source_revision = reader.text()?;
        let compiler_revision = reader.text()?;

        reader.require_records(patch_count, 8)?;
        reader.charge(32 + patch_count * 64)?;
        let mut patches = reserved(patch_count)?;
        for _ in 0..patch_count {
            patches.push(Patch::compile(reader.text()?)?);
        }
        reader.require_records(group_count, 12)?;
        reader.charge(32 + group_count * 8)?;
        let mut remaining_members = member_count;
        let mut groups = reserved(group_count)?;
        for _ in 0..group_count {
            groups.push(reader.group(&mut remaining_members)?);
        }
        if remaining_members != 0 {
            return Err("Radixor v8 group member count mismatch");
        }

        reader.require_records(node_count * 14 + edge_count * 4, 1)?;
        reader.charge(128 + node_count * 25 + edge_count * 4)?;
        let mut nodes = reserved(node_count)?;
        let mut children = reserved(edge_count)?;
        let mut has_parent = reserved(node_count)?;
        has_parent.resize(node_count, false);
        for id in 0..node_count {
            let table = reader.i32(-1, group_count as i32 - 1)?;
            let count = if table >= 0 { groups[table as usize].count } else { 0 };
            if count > edge_count - children.len() {
                return Err("Radixor v8 child slots exceed declared count");
            }
            let end = reader.action(patch_count)?;
            let early = reader.action(patch_count)?;
            if (count == 0 && end == NONE && early == NONE) || (count != 0 && early != NONE) {
                return Err("Invalid Radixor v8 node actions");
            }
            nodes.push(Node { table, first_child: children.len(), end, early });
            for _ in 0..count {
                let child = reader.i32(0, id as i32 - 1)? as u32;
                has_parent[child as usize] = true;
                children.push(child);
            }
        }
        if children.len() != edge_count || has_parent[..node_count - 1].contains(&false) {
            return Err("Invalid Radixor v8 graph connectivity");
        }

        let (input_filter, output_filter) = if filtered {
            let before = reader.filter()?;
            let after = reader.filter()?;
            if before.is_empty() && after.is_empty() {
                return Err("Radixor v8 filter flag requires at least one pass");
            }
            (before, after)
        } else {
            (Vec::new(), Vec::new())
        };
        if !reader.remaining.is_empty() {
            return Err("Trailing data in Radixor v8 payload");
        }
        Ok(Self {
            loop_limit, max_input, key_cap, output_cap, filtered, member_count, grammar_digest,
            source_revision, compiler_revision, patches, groups, nodes, children, input_filter, output_filter,
        })
    }

    fn action(&self, key: &[u16]) -> Checked<i32> {
        let mut node = &self.nodes[self.nodes.len() - 1];
        for &unit in key.iter().rev() {
            if node.early != NONE {
                return Ok(node.early);
            }
            if node.table < 0 {
                return Err("Radixor v8 graph has no action for key");
            }
            let group = self.groups[node.table as usize].find(unit);
            if group < 0 {
                return Err("Radixor v8 graph has no action for key");
            }
            node = &self.nodes[self.children[node.first_child + group as usize] as usize];
        }
        let action = if node.early != NONE { node.early } else { node.end };
        if action == NONE {
            return Err("Radixor v8 graph has no action for key");
        }
        Ok(action)
    }

    fn stem<'a>(&self, input: &'a [u16]) -> Checked<Cow<'a, [u16]>> {
        let key = apply_filter(&self.input_filter, Cow::Borrowed(input), self.key_cap)?;
        let action = self.action(&key)?;
        if action == ORIGINAL {
            return Ok(Cow::Borrowed(input));
        }
        let patched = self.patches[action as usize].apply(key, self.output_cap)?;
        let result = apply_filter(&self.output_filter, patched, self.output_cap)?;
        if result.is_empty() { Ok(Cow::Borrowed(input)) } else { Ok(result) }
    }
}

#[pymethods]
impl TrieV8Core {
    #[new]
    fn new(payload: &Bound<'_, PyBytes>) -> PyResult<Self> {
        Self::parse(payload.as_bytes()).map_err(|error| as_python_error(error, false))
    }

    fn metadata<'py>(&self, py: Python<'py>) -> PyResult<Bound<'py, PyTuple>> {
        let decode = |units: &[u16]| {
            encode_units(py, units)?.call_method1("decode", ("utf-16-be", "surrogatepass"))
        };
        Ok(PyTuple::new_bound(py, [
            self.loop_limit.into_py(py),
            self.max_input.into_py(py),
            self.key_cap.into_py(py),
            self.output_cap.into_py(py),
            self.filtered.into_py(py),
            self.nodes.len().into_py(py),
            self.children.len().into_py(py),
            self.groups.len().into_py(py),
            self.member_count.into_py(py),
            self.patches.len().into_py(py),
            self.grammar_digest.as_str().into_py(py),
            decode(&self.source_revision)?.into_py(py),
            decode(&self.compiler_revision)?.into_py(py),
        ]))
    }

    fn stem_units<'py>(&self, input: &Bound<'py, PyBytes>) -> PyResult<Bound<'py, PyBytes>> {
        let bytes = input.as_bytes();
        if bytes.len() % 2 != 0 || bytes.len() / 2 > self.max_input {
            return Err(PyValueError::new_err("Radixor v8 input exceeds the UTF-16 domain"));
        }
        let units = decode_units(bytes).map_err(|error| as_python_error(error, true))?;
        let result = self.stem(&units).map_err(|error| as_python_error(error, true))?;
        if result.as_ref() == units {
            return Ok(input.clone());
        }
        encode_units(input.py(), &result)
    }
}
