#!/usr/bin/env python3
"""Checks JVM-module class files against the Android SDK's api-versions.xml for minSdk (M1-37, issue 228).

Usage: python3 -I scripts/check_java_api_level.py --api-versions FILE --min-sdk N PATH...   (PATH: a class directory or a .class file)

Android lint's NewApi skips pure JVM modules such as :core:domain, and no core library desugaring is configured, so a Java 9 to 17
member that is newer than minSdk (Stream.toList is API 34, Objects.requireNonNullElse is API 30) compiles and then crashes on old devices.
This reads every field and method reference in the class files and looks it up in api-versions.xml, following the superclass and interface
chain (also through the scanned project classes). A reference to a java/ or android/ class or member that the file does not list, lists with
a `since` above minSdk, or lists with `removed` (a later Android dropped it: Thread.suspend, removed in API 36) is a violation.
invokedynamic bootstrap methods (lambdas, string concatenation) are desugared by D8 and not checked.
It also walks the bytecode and looks up every class that is only named, with no member reference (M1-56): a class literal (`X.class`,
an ldc), a new, anewarray, multianewarray, checkcast or instanceof operand (an array type counts as its element type), a catch type, and
an annotation type, an enum type, a class value or a nested annotation in the (class, field, method, parameter) annotations and the
annotation defaults. The constant pool Class entries that only the InnerClasses attribute or a bootstrap method owner name are not used
by the code and are not looked up.
It also looks up every class a type names (M1-61): the descriptors of the declared fields and methods, of each field and method
reference, of each MethodType and of each (invoke)dynamic call site; the Signature attributes (generic types, bounds, type arguments,
generic throws, an inner class of a generic outer); the Exceptions attribute (throws clause); the StackMapTable frames; and the
annotations in the (class, field, method, Code) type annotation attributes. A malformed descriptor, signature, frame or target fails.
Not read: the debug attributes LocalVariableTable and LocalVariableTypeTable, and the Record attribute, whose components repeat the
descriptors and signatures of the record's fields. Known gaps: an annotation that targets only record components is not looked up (M1-138);
a project class whose parent is a third-party class that is not scanned is not resolved further.

Exit: 0 clean, 1 violations, 2 the check could not run (missing, empty or unreadable api file, no class files, a corrupt class file, bad usage).
Whole-number arithmetic only: a level is the tuple (major, minor) of integers, so `37.0` and `26.1` are above 26.
"""

import argparse
import os
import re
import struct
import sys
import xml.etree.ElementTree as ET
from collections.abc import Callable, Iterator
from typing import Any, NoReturn

Level = tuple[int, int]  # (major, minor)
Span = tuple[Level, Level]  # (since, removed)
Pool = dict[int, tuple[Any, ...]]  # the constant pool: index -> (tag, operands...)
Names = set[str | None]  # class names met; None stands for a primitive
CHECKED_PREFIXES = ("java/", "android/")
ANCHOR_CLASSES = ("java/lang/Object", "java/util/List")  # a file without these is not a platform api-versions.xml
LEVEL = re.compile(r"(\d+)(?:\.(\d+))?")
ONE = (1, 0)
NEVER = (10**9, 0)  # the `removed` level of an entry that Android never removed
MEMBER_ERROR, CLASS_ERROR = "NoSuchMethodError or NoSuchFieldError", "NoClassDefFoundError"
ANNOTATION_ATTRS = ("RuntimeVisibleAnnotations", "RuntimeInvisibleAnnotations")
PARAMETER_ANNOTATION_ATTRS = ("RuntimeVisibleParameterAnnotations", "RuntimeInvisibleParameterAnnotations")
TYPE_ANNOTATION_ATTRS = ("RuntimeVisibleTypeAnnotations", "RuntimeInvisibleTypeAnnotations")
# target_info bytes per type annotation target type (JVMS 4.7.20.1); the localvar targets 0x40 and 0x41 are a table, read in skip_type_target.
TYPE_TARGET_SIZES = {0x00: 1, 0x01: 1, 0x10: 2, 0x11: 2, 0x12: 2, 0x13: 0, 0x14: 0, 0x15: 0, 0x16: 1, 0x17: 2}
TYPE_TARGET_SIZES.update({0x42: 2, 0x43: 2, 0x44: 2, 0x45: 2, 0x46: 2, 0x47: 3, 0x48: 3, 0x49: 3, 0x4A: 3, 0x4B: 3})
# Operand bytes after each JVM opcode that has any; tableswitch, lookupswitch and wide are handled in walk_code.
OPERANDS = {0x10: 1, 0x11: 2, 0x12: 1, 0x13: 2, 0x14: 2, 0x84: 2, 0xA9: 1, 0xB9: 4, 0xBA: 4, 0xBC: 1, 0xC5: 3, 0xC8: 4, 0xC9: 4}
OPERANDS.update({op: 1 for op in (*range(0x15, 0x1A), *range(0x36, 0x3B))})  # loads and stores with an index
OPERANDS.update({op: 2 for op in (*range(0x99, 0xA9), *range(0xB2, 0xB9), 0xBB, 0xBD, 0xC0, 0xC1, 0xC6, 0xC7)})  # branches, fields, invokes, new...
NO_OPERANDS = {*range(0x00, 0x10), *range(0x1A, 0x36), *range(0x3B, 0x84), *range(0x85, 0x99), *range(0xAC, 0xB2), 0xBE, 0xBF, 0xC2, 0xC3}
CLASS_OPCODES = {0xBB, 0xBD, 0xC0, 0xC1, 0xC5}  # new, anewarray, checkcast, instanceof, multianewarray: a 2-byte Class index
LDC_OPCODES = {0x12: ">B", 0x13: ">H"}  # ldc, ldc_w: the entry is a class literal when it is a Class entry


class CheckError(Exception):
    """The check cannot give an answer: the caller must fail, not pass."""


def level(text: str | None, where: str) -> Level:
    m = LEVEL.fullmatch(text.strip()) if text else None
    if not m:
        raise CheckError(f'{where}: unreadable since="{text}"')
    return (int(m.group(1)), int(m.group(2) or 0))


class Api:
    """classes[name] = (since, removed, {member key: (since, removed)}, [(parent, since, removed)]); a member key is "M:name(desc)ret" or "F:name"."""

    def __init__(self, path: str) -> None:
        self.classes: dict[str, tuple[Level, Level, dict[str, Span], list[tuple[str, Level, Level]]]] = {}
        try:
            with open(path, "rb") as f:
                for _, el in ET.iterparse(f):
                    if el.tag == "class":
                        self.add(el)
                        el.clear()
        except OSError as e:
            raise CheckError(f"cannot read api-versions.xml {path}: {e.strerror}") from e
        except ET.ParseError as e:
            raise CheckError(f"{path} is not well-formed XML (truncated?): {e}") from e
        missing = [c for c in ANCHOR_CLASSES if c not in self.classes]
        if missing:
            raise CheckError(f"{path} is not a platform api-versions.xml: it lists no {', '.join(missing)}")

    @staticmethod
    def span(el: ET.Element, where: str) -> Span:
        """(since, removed) of an entry; `removed` is the first API level that no longer has it."""
        removed = level(el.get("removed"), where + " removed") if el.get("removed") is not None else NEVER
        return level(el.get("since", "1"), where), removed

    def add(self, el: ET.Element) -> None:
        name = el.get("name", "")
        since, removed = self.span(el, name)
        members: dict[str, Span] = {}
        parents: list[tuple[str, Level, Level]] = []
        for child in el:
            span = self.span(child, f"{name} {child.get('name')}")
            if child.tag == "method":
                members["M:" + child.get("name", "")] = span
            elif child.tag == "field":
                members["F:" + child.get("name", "")] = span
            elif child.tag in ("extends", "implements"):
                parents.append((child.get("name", ""), *span))
        self.classes[name] = (since, removed, members, parents)


class Reader:
    def __init__(self, data: bytes) -> None:
        self.data, self.pos = data, 0

    def take(self, fmt: str) -> int:
        size = struct.calcsize(fmt)
        if self.pos + size > len(self.data):
            raise CheckError("class file is truncated")
        v: int
        (v,) = struct.unpack_from(fmt, self.data, self.pos)
        self.pos += size
        return v

    def advance(self, n: int) -> None:
        if self.pos + n > len(self.data):
            raise CheckError("class file is truncated")
        self.pos += n

    def raw(self, n: int) -> bytes:
        self.advance(n)
        return self.data[self.pos - n : self.pos]


def utf8_at(pool: Pool, idx: int) -> str:
    """The text of a Utf8 constant pool entry; an index that names anything else is a corrupt class file."""
    entry = pool[idx]
    if entry[0] != 1:
        raise CheckError("class file is corrupt (a name index points at a constant that is not a Utf8 entry)")
    text: str = entry[1]
    return text


def descriptor_class(desc: str) -> str | None:
    """The class a field descriptor names, looking through array types; None for a primitive."""
    desc = desc.lstrip("[")
    return desc[1:-1] if desc.startswith("L") and desc.endswith(";") else None


def entry_class(name: str) -> str | None:
    """The class a constant pool Class entry names: an array type counts as its element type."""
    return descriptor_class(name) if name.startswith("[") else name


class TypeParser:
    """The classes a descriptor (generic=False) or a Signature attribute (generic=True, JVMS 4.7.9.1) names; anything malformed fails.

    A field and a method descriptor, and a class, field and method signature, share one grammar here: [type parameters] then either
    `(` parameters `)` result [throws] or one or more types. An inner class of a generic outer (`LOuter<..>.In<..>;`) names Outer and Outer$In."""

    def __init__(self, text: str, generic: bool) -> None:
        self.text, self.pos, self.generic = text, 0, generic
        self.names: set[str] = set()

    def fail(self) -> NoReturn:
        raise CheckError(f"class file has an unreadable {'signature' if self.generic else 'descriptor'} {self.text!r}")

    def peek(self) -> str:
        return self.text[self.pos] if self.pos < len(self.text) else ""

    def expect(self, ch: str) -> None:
        if self.peek() != ch:
            self.fail()
        self.pos += 1

    def identifier(self, stops: str) -> str:
        start = self.pos
        while self.peek() and self.peek() not in stops:
            self.pos += 1
        if self.pos == start:
            self.fail()
        return self.text[start : self.pos]

    def parse(self) -> set[str]:
        if self.generic and self.peek() == "<":  # type parameters: a name, a class bound (may be empty), interface bounds
            self.pos += 1
            while True:
                self.identifier(".;[/<>:")
                self.expect(":")
                if self.peek() in ("L", "T", "["):
                    self.reference()
                while self.peek() == ":":
                    self.pos += 1
                    self.reference()
                if self.peek() == ">":
                    break
            self.pos += 1
        if self.peek() == "(":
            self.pos += 1
            while self.peek() != ")":
                self.java_type()
            self.pos += 1
            if self.peek() == "V":
                self.pos += 1
            else:
                self.java_type()
            while self.generic and self.peek() == "^":  # throws: a class or a type variable
                self.pos += 1
                if self.peek() not in ("L", "T"):
                    self.fail()
                self.reference()
        else:
            self.java_type()
            while self.generic and self.pos < len(self.text):  # a class signature's interfaces
                self.reference()
        if self.pos != len(self.text):
            self.fail()
        return self.names

    def java_type(self) -> None:
        if self.peek() and self.peek() in "BCDFIJSZ":
            self.pos += 1
        else:
            self.reference()

    def reference(self) -> None:
        ch = self.peek()
        if ch == "[":
            self.pos += 1
            self.java_type()
        elif ch == "T" and self.generic:
            self.pos += 1
            self.identifier(".;[/<>:")
            self.expect(";")
        elif ch == "L":
            self.pos += 1
            name = self.identifier(".;[<>:" if self.generic else ".;[")
            while True:
                if self.generic and self.peek() == "<":
                    self.type_arguments()
                if not (self.generic and self.peek() == "."):
                    break
                self.names.add(name)
                self.pos += 1
                name += "$" + self.identifier(".;[/<>:")
            self.expect(";")
            self.names.add(name)
        else:
            self.fail()

    def type_arguments(self) -> None:
        self.pos += 1
        if self.peek() == ">":
            self.fail()
        while self.peek() != ">":
            if self.peek() == "*":
                self.pos += 1
                continue
            if self.peek() in ("+", "-"):
                self.pos += 1
            self.reference()
        self.pos += 1


def type_classes(text: str, generic: bool = False) -> set[str]:
    return TypeParser(text, generic).parse()


def read_stack_map(r: Reader, class_entry: Callable[[int], str | None], found: Names) -> None:
    """A StackMapTable (JVMS 4.7.4): the class of each Object_variable_info goes to `found`; a reserved frame or unknown tag fails."""

    def types(count: int) -> None:
        for _ in range(count):
            tag = r.take(">B")
            if tag == 7:  # Object_variable_info
                found.add(class_entry(r.take(">H")))
            elif tag == 8:  # Uninitialized_variable_info: a code offset
                r.advance(2)
            elif tag > 6:
                raise CheckError(f"class file has an unknown stack map verification type {tag}")

    for _ in range(r.take(">H")):
        frame = r.take(">B")
        if 128 <= frame <= 246:
            raise CheckError(f"class file has a reserved stack map frame type {frame}")
        if frame >= 247:
            r.advance(2)  # offset_delta
        if 64 <= frame <= 127 or frame == 247:  # same_locals_1_stack_item (extended)
            types(1)
        elif 252 <= frame <= 254:  # append
            types(frame - 251)
        elif frame == 255:  # full_frame: locals, then stack
            types(r.take(">H"))
            types(r.take(">H"))


def skip_type_target(r: Reader) -> None:
    """Step over a type annotation's target_info and type_path (JVMS 4.7.20); what follows is an ordinary annotation."""
    target = r.take(">B")
    if target in (0x40, 0x41):  # localvar_target: a table of (start_pc, length, index)
        r.advance(6 * r.take(">H"))
    elif target in TYPE_TARGET_SIZES:
        r.advance(TYPE_TARGET_SIZES[target])
    else:
        raise CheckError(f"class file has an unknown type annotation target {target:#x}")
    r.advance(2 * r.take(">B"))  # type_path: (kind, argument index) pairs


def walk_code(code: bytes) -> Iterator[tuple[int, int]]:
    """Yield (opcode, constant pool index) for each instruction that names a class or loads a constant; fail on an unreadable instruction."""
    r = Reader(code)
    while r.pos < len(code):
        op = r.take(">B")
        if op in CLASS_OPCODES:
            yield op, r.take(">H")
            r.advance(OPERANDS[op] - 2)  # multianewarray: the dimensions
        elif op in LDC_OPCODES:
            yield op, r.take(LDC_OPCODES[op])
        elif op in (0xAA, 0xAB):  # tableswitch, lookupswitch: padded to a multiple of 4 from the start of the code
            r.advance(-r.pos % 4)
            r.advance(4)  # default
            if op == 0xAA:
                low, high = r.take(">i"), r.take(">i")
                size = 4 * (high - low + 1)
            else:
                size = 8 * r.take(">i")
            if size < 0:
                raise CheckError("class file has a switch with a negative size")
            r.advance(size)
        elif op == 0xC4:  # wide: iinc takes two 2-byte operands, the loads, stores and ret one
            op2 = r.take(">B")
            if op2 in (0x84, *range(0x15, 0x1A), *range(0x36, 0x3B), 0xA9):
                r.advance(4 if op2 == 0x84 else 2)
            else:
                raise CheckError(f"class file has an unreadable wide instruction (opcode {op2:#x})")
        elif op in OPERANDS or op in NO_OPERANDS:
            r.advance(OPERANDS.get(op, 0))
        else:
            raise CheckError(f"class file has an unknown opcode {op:#x}")


def read_annotation(r: Reader, utf8: Callable[[int], str], found: Names) -> None:
    found.add(descriptor_class(utf8(r.take(">H"))))
    for _ in range(r.take(">H")):
        r.advance(2)  # element name
        read_element_value(r, utf8, found)


def read_element_value(r: Reader, utf8: Callable[[int], str], found: Names) -> None:
    tag = chr(r.take(">B"))
    if tag in "BCDFIJSZs":
        r.advance(2)
    elif tag == "e":  # enum constant: the type is a descriptor
        found.add(descriptor_class(utf8(r.take(">H"))))
        r.advance(2)
    elif tag == "c":  # class value: a return descriptor
        found.add(descriptor_class(utf8(r.take(">H"))))
    elif tag == "@":
        read_annotation(r, utf8, found)
    elif tag == "[":
        for _ in range(r.take(">H")):
            read_element_value(r, utf8, found)
    else:
        raise CheckError(f"class file has an unknown annotation value tag {tag!r}")


def scan_attributes(r: Reader, pool: Pool, found: Names, excluded: set[int]) -> None:
    """Read an attribute table. Adds the classes that code, annotations, signatures, throws clauses and stack map frames name to `found`
    and the bootstrap Methodref indexes to `excluded`. A Code attribute's own attributes (StackMapTable, type annotations) are read too.
    An attribute that is read must end where its length says: bytes left over mean it was misread, so the check fails."""

    def utf8(idx: int) -> str:
        return utf8_at(pool, idx)

    def class_entry(idx: int) -> str | None:
        if pool[idx][0] != 7:
            raise CheckError("class file is corrupt (a class index points at a constant that is not a class)")
        return entry_class(utf8(pool[idx][1]))

    for _ in range(r.take(">H")):
        attr = utf8(r.take(">H"))
        body = Reader(r.raw(r.take(">I")))
        if attr == "BootstrapMethods":
            for _ in range(body.take(">H")):
                excluded.add(pool[body.take(">H")][2])
                body.advance(2 * body.take(">H"))
        elif attr in ANNOTATION_ATTRS:
            for _ in range(body.take(">H")):
                read_annotation(body, utf8, found)
        elif attr in PARAMETER_ANNOTATION_ATTRS:
            for _ in range(body.take(">B")):
                for _ in range(body.take(">H")):
                    read_annotation(body, utf8, found)
        elif attr in TYPE_ANNOTATION_ATTRS:
            for _ in range(body.take(">H")):
                skip_type_target(body)
                read_annotation(body, utf8, found)
        elif attr == "AnnotationDefault":
            read_element_value(body, utf8, found)
        elif attr == "Signature":
            found.update(type_classes(utf8(body.take(">H")), generic=True))
        elif attr == "Exceptions":
            for _ in range(body.take(">H")):
                found.add(class_entry(body.take(">H")))
        elif attr == "StackMapTable":
            read_stack_map(body, class_entry, found)
        elif attr == "Code":
            body.advance(4)  # max_stack, max_locals
            for op, idx in walk_code(body.raw(body.take(">I"))):
                if op in CLASS_OPCODES or pool[idx][0] == 7:  # an ldc names a class literal when its entry is a Class entry
                    found.add(class_entry(idx))
            for _ in range(body.take(">H")):  # exception table: a catch type of 0 is a finally
                body.advance(6)
                catch_type = body.take(">H")
                if catch_type:
                    found.add(class_entry(catch_type))
            scan_attributes(body, pool, found, excluded)
        else:
            continue  # an attribute that names no class the code uses (InnerClasses, SourceFile, LineNumberTable...)
        if body.pos != len(body.data):
            raise CheckError(f"class file has a {attr} attribute with {len(body.data) - body.pos} byte(s) left over")


def parse_class(data: bytes) -> tuple[str | None, str | None, list[str | None], set[str], list[tuple[str, str, str]], set[str]]:
    """(name, super, interfaces, declared member keys, refs, named classes); a ref is (owner, member key, display)."""
    r = Reader(data)
    if r.take(">I") != 0xCAFEBABE:
        raise CheckError("not a class file (bad magic)")
    r.advance(4)  # minor, major
    count = r.take(">H")
    pool: Pool = {}
    i = 1
    while i < count:
        tag = r.take(">B")
        if tag == 1:
            pool[i] = (1, r.raw(r.take(">H")).decode("utf-8", errors="replace"))
        elif tag in (3, 4):
            r.advance(4)
            pool[i] = (tag,)
        elif tag in (5, 6):
            r.advance(8)
            pool[i] = (tag,)
            i += 1  # long and double take two slots
        elif tag in (7, 8, 16, 19, 20):
            pool[i] = (tag, r.take(">H"))
        elif tag in (9, 10, 11, 12, 17, 18):
            pool[i] = (tag, r.take(">H"), r.take(">H"))
        elif tag == 15:
            pool[i] = (15, r.take(">B"), r.take(">H"))
        else:
            raise CheckError(f"class file has an unknown constant pool tag {tag}")
        i += 1

    def utf8(idx: int) -> str:
        return utf8_at(pool, idx)

    def class_name(idx: int) -> str | None:
        return utf8(pool[idx][1]) if idx else None

    try:
        r.advance(2)  # access flags
        name = class_name(r.take(">H"))
        sup = class_name(r.take(">H"))
        interfaces = [class_name(r.take(">H")) for _ in range(r.take(">H"))]
        declared = set()
        named: Names = set()  # classes that code (class literals, casts, catch types...) and annotations name
        excluded: set[int] = set()  # Methodref entries that only name a bootstrap method of an invokedynamic
        for kind in ("F", "M"):
            for _ in range(r.take(">H")):
                r.advance(2)
                n, d = utf8(r.take(">H")), utf8(r.take(">H"))
                declared.add(f"F:{n}" if kind == "F" else f"M:{n}{d}")
                named.update(type_classes(d))
                scan_attributes(r, pool, named, excluded)
        scan_attributes(r, pool, named, excluded)
        refs = []
        for idx, e in pool.items():
            if e[0] in (9, 10, 11) and idx not in excluded:
                owner, nat = class_name(e[1]), pool[e[2]]
                if owner is None:  # class index 0
                    raise CheckError("class file is corrupt (a member reference names no class)")
                n, d = utf8(nat[1]), utf8(nat[2])
                refs.append((owner, f"F:{n}" if e[0] == 9 else f"M:{n}{d}", f"{owner}.{n}" if e[0] == 9 else f"{owner}.{n}{d}"))
                named.update(type_classes(d))
            elif e[0] == 16:  # MethodType (a bootstrap argument: a lambda's type)
                named.update(type_classes(utf8(e[1])))
            elif e[0] in (17, 18):  # Dynamic, InvokeDynamic: the call site's descriptor
                named.update(type_classes(utf8(pool[e[2]][2])))
    except (KeyError, IndexError, TypeError, RecursionError) as e:
        raise CheckError(f"class file is corrupt ({type(e).__name__})") from e
    return name, sup, interfaces, declared, refs, {n for n in named if n is not None}


class Checker:
    def __init__(self, api: Api, min_sdk: int) -> None:
        self.api, self.limit = api, (min_sdk, 0)
        self.project: dict[str | None, tuple[str | None, list[str | None], set[str]]] = {}  # scanned class name -> (super, interfaces, declared member keys)

    def lookup(self, owner: str, key: str) -> tuple[Span | None, bool]:
        """((lowest level at which `owner` has the member, level that removed it or NEVER), whether a parent was unknown).

        The first element is None when the member is on no path; a path on which nothing was removed wins over one that was."""
        found: list[Span] = []
        opaque = False
        seen: set[tuple[str, Level, Level]] = set()
        queue = [(owner, ONE, NEVER)]
        while queue:
            state = queue.pop()
            if state in seen:
                continue
            seen.add(state)
            cls, lvl, gone = state
            if cls in self.api.classes:
                since, removed, members, parents = self.api.classes[cls]
                lvl, gone = max(lvl, since), min(gone, removed)
                if key in members:
                    found.append((max(lvl, members[key][0]), min(gone, members[key][1])))
            elif cls in self.project:
                sup, interfaces, declared = self.project[cls]
                if key in declared:
                    found.append((lvl, gone))
                parents = [(p, ONE, NEVER) for p in [sup, *interfaces] if p]
            else:
                opaque = opaque or not cls.startswith(CHECKED_PREFIXES)
                continue
            queue += [(p, max(lvl, since), min(gone, removed)) for p, since, removed in parents]
        if not found and "java/lang/Object" in self.api.classes and key in self.api.classes["java/lang/Object"][2]:
            found.append(self.api.classes["java/lang/Object"][2][key])
        alive = [f for f in found if f[1] == NEVER]
        if alive:
            return min(alive), opaque
        return (min(f[0] for f in found), max(f[1] for f in found)) if found else None, opaque

    def unknown(self, cls: str) -> bool:
        return cls.startswith(CHECKED_PREFIXES) and cls not in self.api.classes

    def problem(self, shown: str, lvl: Level, gone: Level, error: str = MEMBER_ERROR) -> str | None:
        if gone != NEVER:
            return f"{shown} was removed in API {fmt(gone)} ({error} on newer Android)"
        return f"{shown} requires API {fmt(lvl)} (minSdk {self.limit[0]})" if lvl > self.limit else None

    def check_ref(self, owner: str, key: str, shown: str) -> str | None:
        if owner.startswith("["):
            return None
        if owner in self.project or owner in self.api.classes:
            found, opaque = self.lookup(owner, key)
            if found is None:
                return None if opaque else f"{shown} is not in the Android API (api-versions.xml lists no such member)"
            return self.problem(shown, *found)
        return f"{shown} is not in the Android API (api-versions.xml lists no class {owner})" if self.unknown(owner) else None

    def check_class(self, cls: str) -> str | None:
        if cls in self.api.classes:
            return self.problem(f"class {cls}", *self.api.classes[cls][:2], error=CLASS_ERROR)
        return f"class {cls} is not in the Android API (api-versions.xml lists no such class)" if self.unknown(cls) else None

    def check_header(self, name: str | None, sup: str | None, interfaces: list[str | None]) -> Iterator[str]:
        for parent in [sup, *interfaces]:
            if parent and self.unknown(parent):
                yield f"{name} extends or implements {parent}, which is not in the Android API (api-versions.xml lists no such class)"
            elif parent in self.api.classes:
                msg = self.problem(f"{name} extends or implements {parent}, which", *self.api.classes[parent][:2])
                if msg:
                    yield msg


def fmt(lvl: Level) -> str:
    return str(lvl[0]) if lvl[1] == 0 else f"{lvl[0]}.{lvl[1]}"


def class_files(paths: list[str]) -> list[str]:
    found: list[str] = []
    for p in paths:
        if os.path.isfile(p):
            found.append(p)
        elif os.path.isdir(p):
            found += [os.path.join(d, f) for d, _, fs in os.walk(p) for f in fs if f.endswith(".class")]
        else:
            raise CheckError(f"{p} does not exist")
    if not found:
        raise CheckError("no class files found under " + " ".join(paths))
    return sorted(found)


def run(api_path: str, min_sdk: int, paths: list[str]) -> tuple[int, list[str]]:
    checker = Checker(Api(api_path), min_sdk)
    parsed = []
    for path in class_files(paths):
        try:
            with open(path, "rb") as f:
                parsed.append(parse_class(f.read()))
        except CheckError as e:
            raise CheckError(f"{path}: {e}") from e
    for name, sup, interfaces, declared, _, _ in parsed:
        checker.project[name] = (sup, interfaces, declared)
    problems: set[str] = set()
    for name, sup, interfaces, _, refs, named in parsed:
        problems.update(f"{name}: {p}" for p in checker.check_header(name, sup, interfaces))
        problems.update(f"{name}: {m}" for m in map(checker.check_class, sorted(named)) if m)
        for owner, key, shown in refs:
            msg = checker.check_ref(owner, key, shown)
            if msg:
                problems.add(f"{name}: {msg}")
    return len(parsed), sorted(problems)


def main(argv: list[str]) -> int:
    ap = argparse.ArgumentParser(description=(__doc__ or "").splitlines()[0])
    ap.add_argument("--api-versions", required=True)
    ap.add_argument("--min-sdk", required=True)
    ap.add_argument("paths", nargs="+")
    try:
        args = ap.parse_args(argv)
    except SystemExit:
        return 2
    try:
        if not args.min_sdk.isdigit():
            raise CheckError(f"--min-sdk must be a whole number, not {args.min_sdk!r}")
        scanned, problems = run(args.api_versions, int(args.min_sdk), args.paths)
    except CheckError as e:
        print(f"java-api-level: cannot check: {e}")
        return 2
    for p in problems:
        print(f"java-api-level: {p}")
    if problems:
        print(f"java-api-level: {len(problems)} reference(s) above minSdk {args.min_sdk} in {scanned} class file(s)")
        return 1
    print(f"java-api-level: {scanned} class file(s) use only API {args.min_sdk} or older")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
