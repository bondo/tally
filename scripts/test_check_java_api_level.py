"""Tests for scripts/check_java_api_level.py (M1-37, issue 228). Run: python3 -I scripts/test_check_java_api_level.py

The checker scans compiled JVM-module classes for references to java/ and android/ members and checks each against the SDK's
api-versions.xml for minSdk 26 (lint NewApi skips pure JVM modules). Fixtures are Java sources compiled here with
`javac --release 17`, checked against a small hand-written api-versions.xml in the real format, so no SDK is needed.
The real file is exercised end to end by scripts/test_java_api_level_gate.py (Gradle). Every bad case must fail closed.
"""

import os
import re
import subprocess
import sys
import tempfile
import unittest
from collections.abc import Sequence

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import ci_jobs  # noqa: E402  # justified: must follow the sys.path insert above

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, ".."))
CHECKER = os.path.join(HERE, "check_java_api_level.py")

SOURCES = {
    "StreamToList": "class StreamToList { static java.util.List<String> f(java.util.stream.Stream<String> s) { return s.toList(); } }",
    "NonNullElse": 'class NonNullElse { static String f(String a) { return java.util.Objects.requireNonNullElse(a, "x"); } }',
    "Api26": (
        "class Api26 { static Object f(String a) { Runnable r = () -> { };"
        ' return java.util.Objects.requireNonNull(a) + "/" + java.time.LocalDate.now() + Local.id(r); } }'
        " class Local { static Object id(Object o) { return o; } }"
    ),
    "InheritedOld": "class InheritedOld { static Object f(java.util.ArrayList<String> l) { return l.stream(); } }",
    "InheritedNew": "class InheritedNew { static Object[] f(java.util.ArrayList<String> l) { return l.toArray(String[]::new); } }",
    "NewField": "class NewField { static Object f() { return System.out; } }",
    "NotInApi": "class NotInApi { static Object f() { return java.net.http.HttpClient.newHttpClient(); } }",
    "NoSuchMember": 'class NoSuchMember { static Object f() { return "x".describeConstable(); } }',
    "NewInterface": "class NewInterface implements java.util.random.RandomGenerator { public long nextLong() { return 0; } }",
    "InheritedProject": (
        "class InheritedProject { static Object[] f(MyList l) { return l.toArray(String[]::new); } static Object g(MyList l) { return l.stream(); } }"
        " class MyList extends java.util.ArrayList<String> { }"
    ),
    "Removed": "class Removed { static void f(Thread t) { t.suspend(); } }",
    "ArrayClone": "class ArrayClone { static Object f(String[] a) { return a.clone(); } }",
    # Class references without a member reference (M1-56): the class is only named by a class literal, a checkcast, an instanceof, a
    # catch type, an array type or an annotation. HexFormat is API 34 in the fixture file, so each is above minSdk 26.
    "ClassLiteralNew": "class ClassLiteralNew { static Object f() { return java.util.HexFormat.class; } }",
    "ClassLiteralNotInApi": "class ClassLiteralNotInApi { static Object f() { return java.net.http.HttpClient.class; } }",
    "CheckcastNew": "class CheckcastNew { static Object f(Object o) { return (java.util.HexFormat) o; } }",
    "InstanceofNew": "class InstanceofNew { static boolean f(Object o) { return o instanceof java.util.HexFormat; } }",
    "CatchNew": "class CatchNew { static void f(Runnable r) { try { r.run(); } catch (java.io.UncheckedIOException e) { return; } } }",
    "AnewarrayNew": "class AnewarrayNew { static Object f() { return new java.util.HexFormat[0]; } }",
    "CheckcastArrayNew": "class CheckcastArrayNew { static Object f(Object o) { return (java.util.HexFormat[][]) o; } }",
    "AnnotationNew": "@FunctionalInterface interface AnnotationNew { void f(); }",  # runtime-visible; FunctionalInterface is API 34 in the fixture
    "AnnotationOnClass": "@Holder(type = java.util.HexFormat.class) class AnnotationOnClass { }",  # class-retention: RuntimeInvisibleAnnotations
    "AnnotationOnField": "class AnnotationOnField { @Holder(type = java.util.HexFormat.class) int x; }",
    "AnnotationOnMethod": "class AnnotationOnMethod { @Holder(type = java.util.HexFormat.class) void f() { } }",
    "AnnotationOnParameter": "class AnnotationOnParameter { void f(int a, @Holder(type = java.util.HexFormat.class) int b) { } }",
    "AnnotationEnumValue": "@Holder(state = Thread.State.NEW) class AnnotationEnumValue { }",
    "AnnotationNested": "@Holder(nested = @Inner(type = java.util.HexFormat.class)) class AnnotationNested { }",
    "AnnotationArray": "@Holder(types = { String.class, java.util.HexFormat.class }) class AnnotationArray { }",
    "AnnotationDefault": "@interface AnnotationDefault { Class<?> type() default java.util.HexFormat.class; }",
    "AnnotationOldTypes": (
        "@Holder(type = String.class, types = { Object.class }, name = \"n\", count = 3, flag = true, ratio = 1.5, big = 5L, ch = 'c',"
        " state = Thread.State.NEW)"
        " class AnnotationOldTypes { }"
    ),
    "MultiNew": "class MultiNew { static Object f() { return new java.util.HexFormat[1][1]; } }",  # multianewarray
    "ParamVisible": "class ParamVisible { void f(int a, @VisibleHolder(type = java.util.HexFormat.class) int b) { } }",  # RuntimeVisibleParameterAnnotations
    # Passing cases: old classes in every position, a primitive class literal and arrays, a try/finally (catch type 0), lambda, string concat.
    "ClassRefsOld": (
        "class ClassRefsOld { @Deprecated static Object f(Object o, Runnable r) { Runnable lambda = () -> { };"
        ' try { r.run(); } catch (RuntimeException e) { return "x" + o; } finally { lambda.run(); }'
        " int[] ints = (int[]) o; String[][] grid = new String[1][1]; boolean b = o instanceof java.util.List;"
        " return String.class == o ? (Object) ints : (b ? LocalRef.class : grid); } }"
        " class LocalRef { }"
    ),
    # Classes named only in a descriptor, a Signature, a throws clause or a type annotation (M1-61): HexFormat (API 34) is named
    # nowhere else in the class file (Sink, Outer and TypeUse are separate class files, so each fixture is checked on its own).
    "DescriptorField": "class DescriptorField { java.util.HexFormat h; }",
    "DescriptorArrayField": "class DescriptorArrayField { java.util.HexFormat[][] h; }",
    "DescriptorParameter": "abstract class DescriptorParameter { abstract void f(int a, java.util.HexFormat h); }",
    "DescriptorReturn": "abstract class DescriptorReturn { abstract java.util.HexFormat f(); }",
    "DescriptorMethodRef": "class DescriptorMethodRef { static void f() { Sink.take(null); } }",
    "DescriptorFieldRef": "class DescriptorFieldRef { static Object f() { return Sink.h; } }",
    "Sink": "class Sink { static java.util.HexFormat h; static void take(java.util.HexFormat h) { } }",
    "SignatureField": "class SignatureField { java.util.List<java.util.HexFormat> l; }",
    "SignatureSuperclass": "class SignatureSuperclass extends java.util.ArrayList<java.util.HexFormat> { }",
    "SignatureBound": "class SignatureBound { <T extends java.util.HexFormat> void f() { } }",
    "SignatureInterfaceBound": "class SignatureInterfaceBound<T extends Runnable & java.util.List<java.util.HexFormat>> { }",
    "SignatureWildcard": "class SignatureWildcard { java.util.List<? super java.util.HexFormat> f(java.util.List<?> a) { return null; } }",
    "SignatureInner": "class SignatureInner { Outer<java.util.HexFormat>.In<String> f; }",  # LOuter<Ljava/util/HexFormat;>.In<...>;
    "Outer": "class Outer<T> { class In<U> { } }",
    "ThrowsClause": "abstract class ThrowsClause { abstract void f() throws java.io.UncheckedIOException; }",
    "TypeAnnotationField": "class TypeAnnotationField { java.util.List<@TypeUse(type = java.util.HexFormat.class) String> l; }",
    "TypeAnnotationMethod": "class TypeAnnotationMethod { void f(@TypeUse(type = java.util.HexFormat.class) Object o) { } }",
    "TypeAnnotationCode": "class TypeAnnotationCode { static Object f(Object o) { return (@TypeUse(type = java.util.HexFormat.class) String) o; } }",
    "TypeUse": ("@java.lang.annotation.Target(java.lang.annotation.ElementType.TYPE_USE) @interface TypeUse { Class<?> type() default Object.class; }"),
    # Passing: old classes in every generic position (type variables, arrays, wildcards, an inner class of a generic outer, a generic throws)
    # and a TYPE_USE annotation in every position javac writes (class, field, method and Code type annotations; Code has stack map frames).
    "SignaturesOld": (
        "class SignaturesOld<T extends Runnable> extends java.util.ArrayList<T[]> { Outer<String>.In<T> g;"
        " <E extends RuntimeException> java.util.List<? extends T> f(java.util.List<?> a, int[] b, T c) throws E { return null; } }"
    ),
    "TypeAnnotationsOld": (
        "class TypeAnnotationsOld<@TypeUse T extends @TypeUse Object> extends @TypeUse Object { @TypeUse Object f;"
        " <@TypeUse U extends @TypeUse Object> @TypeUse Object m(@TypeUse TypeAnnotationsOld<T> this, @TypeUse Object p)"
        " throws @TypeUse RuntimeException { @TypeUse Object x = p; x.toString();"
        " try { p.toString(); } catch (@TypeUse RuntimeException e) { return e; }"
        " boolean b = p instanceof @TypeUse String; Object n = new @TypeUse Object(); return b ? n : (@TypeUse String) p; } }"
    ),
}
# The bytecode walk must step over every instruction length: a switch (padding to 4 bytes at each alignment), `wide`, and ldc_w
# (a class constant above pool index 255), each followed by a class literal that has to be reached.
for pad in range(4):
    for kind, cases in (
        ("Table", "case 1: return 1; case 2: return 2; case 3: return 3;"),
        ("Lookup", "case 1: return 1; case 100: return 2; case 10000: return 3;"),
    ):
        SOURCES[f"Switch{kind}{pad}"] = (
            f"class Switch{kind}{pad} {{ static Object f(int x) {{ {'x++; ' * pad}switch (x) {{ {cases} default: break; }}"
            f" return java.util.HexFormat.class; }} }}"
        )
SOURCES["WideLocals"] = (
    "class WideLocals { static Object f() { " + " ".join(f"int v{i} = {i};" for i in range(260)) + " v259++; v258 += v259 + v257;"
    " return java.util.HexFormat.class; } }"
)
SOURCES["WideIncrement"] = (  # wide iinc with a constant that is not 1: its bytes must be skipped, not decoded as instructions
    "class WideIncrement { static Object f() { " + " ".join(f"int v{i} = {i};" for i in range(260)) + " v259 += 1000; return java.util.HexFormat.class; } }"
)
SOURCES["LdcWide"] = (
    "class LdcWide { static Object f() { Object[] a = { " + ", ".join(f'"s{i}"' for i in range(300)) + " }; return java.util.HexFormat.class; } }"
)
SOURCES["Holder"] = (
    "@interface Holder { Class<?> type() default Object.class; Class<?>[] types() default { }; Thread.State state() default Thread.State.NEW;"
    ' Inner nested() default @Inner; Inner[] more() default { }; String name() default ""; int count() default 0; boolean flag() default false;'
    " double ratio() default 0;"
    " long big() default 0; char ch() default 'a'; }"
)
SOURCES["VisibleHolder"] = "@java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME) @interface VisibleHolder { Class<?> type(); }"
SOURCES["Inner"] = "@interface Inner { Class<?> type() default Object.class; }"

API = """<?xml version="1.0" encoding="utf-8"?>
<api version="4">
	<sdk id="30" shortname="R-ext" name="R Extensions" reference="android/os/Build$VERSION_CODES$R"/>
	<class name="java/lang/Object" since="1">
		<method name="&lt;init>()V"/>
		<method name="toString()Ljava/lang/String;"/>
	</class>
	<class name="java/lang/String" since="1">
		<extends name="java/lang/Object"/>
		<method name="&lt;init>()V"/>
		<method name="valueOf(Ljava/lang/Object;)Ljava/lang/String;"/>
	</class>
	<class name="java/lang/System" since="1">
		<extends name="java/lang/Object"/>
		<field name="out" since="30"/>
	</class>
	<class name="java/lang/Thread" since="1">
		<extends name="java/lang/Object"/>
		<method name="suspend()V" removed="36"/>
	</class>
	<class name="java/lang/Runnable" since="1"><method name="run()V"/></class>
	<class name="java/lang/Throwable" since="1"><extends name="java/lang/Object"/></class>
	<class name="java/io/Serializable" since="1"/>
	<class name="java/lang/RuntimeException" since="1"><extends name="java/lang/Object"/></class>
	<class name="java/lang/Deprecated" since="1"/>
	<class name="java/lang/FunctionalInterface" since="34"/>
	<class name="java/lang/annotation/Annotation" since="1"/>
	<class name="java/lang/annotation/Retention" since="1"/>
	<class name="java/lang/annotation/Target" since="1"/>
	<class name="java/lang/annotation/ElementType" since="1"><extends name="java/lang/Object"/></class>
	<class name="java/lang/annotation/RetentionPolicy" since="1"><extends name="java/lang/Object"/></class>
	<class name="java/lang/Thread$State" since="1"><extends name="java/lang/Object"/></class>
	<class name="java/io/UncheckedIOException" since="34"><extends name="java/lang/RuntimeException"/></class>
	<class name="java/util/HexFormat" since="34"><extends name="java/lang/Object"/></class>
	<class name="java/lang/Class" since="1"><extends name="java/lang/Object"/></class>
	<class name="java/util/Collection" since="1">
		<method name="stream()Ljava/util/stream/Stream;" since="24"/>
		<method name="toArray(Ljava/util/function/IntFunction;)[Ljava/lang/Object;" since="33"/>
	</class>
	<class name="java/util/List" since="1"><extends name="java/lang/Object"/><implements name="java/util/Collection"/></class>
	<class name="java/util/ArrayList" since="1"><extends name="java/lang/Object"/><implements name="java/util/List"/></class>
	<class name="java/util/Objects" since="19">
		<extends name="java/lang/Object"/>
		<method name="requireNonNull(Ljava/lang/Object;)Ljava/lang/Object;"/>
		<method name="requireNonNullElse(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;" since="30"/>
	</class>
	<class name="java/util/stream/Stream" since="24">
		<method name="toList()Ljava/util/List;" since="34"/>
	</class>
	<class name="java/time/LocalDate" since="26">
		<extends name="java/lang/Object"/>
		<method name="now()Ljava/time/LocalDate;"/>
	</class>
</api>
"""


def run(*args: str) -> tuple[int, str]:
    r = subprocess.run([sys.executable, "-I", CHECKER, *args], capture_output=True, text=True, timeout=60)  # a hang is a failure
    return r.returncode, r.stdout + r.stderr


def synthetic_class(
    code: bytes = b"\xb1",
    catch_type: int = 0,
    extra_pool: Sequence[bytes] = (),
    attributes: Sequence[tuple[int, bytes]] = (),
    code_attributes: Sequence[tuple[int, bytes]] = (),
    code_tail: bytes = b"",
) -> bytes:
    """A minimal class file `Synth` whose static method f()V has the given bytecode (and one catch handler of catch_type over it).

    extra_pool entries are raw constant pool entries numbered from 8; attributes and code_attributes are (name pool index, body) pairs
    on the class and on the Code attribute; code_tail is appended to the Code attribute after its attribute table."""

    def utf8(text: str) -> bytes:
        return b"\x01" + len(text).to_bytes(2, "big") + text.encode()

    def table_of(pairs: Sequence[tuple[int, bytes]]) -> bytes:
        return len(pairs).to_bytes(2, "big") + b"".join(idx.to_bytes(2, "big") + len(data).to_bytes(4, "big") + data for idx, data in pairs)

    pool = [utf8("Synth"), b"\x07\x00\x01", utf8("java/lang/Object"), b"\x07\x00\x03", utf8("f"), utf8("()V"), utf8("Code"), *extra_pool]
    table = b"\x00\x01" + (0).to_bytes(2, "big") + len(code).to_bytes(2, "big") + (0).to_bytes(2, "big") + catch_type.to_bytes(2, "big")
    body = b"\x00\x01\x00\x01" + len(code).to_bytes(4, "big") + code + table + table_of(code_attributes) + code_tail
    method = b"\x00\x09\x00\x05\x00\x06\x00\x01\x00\x07" + len(body).to_bytes(4, "big") + body
    return (
        b"\xca\xfe\xba\xbe\x00\x00\x00\x3d"
        + (len(pool) + 1).to_bytes(2, "big")
        + b"".join(pool)
        + b"\x00\x20\x00\x02\x00\x04\x00\x00\x00\x00\x00\x01"
        + method
        + table_of(attributes)
    )


def utf8_entry(text: str) -> bytes:
    return b"\x01" + len(text).to_bytes(2, "big") + text.encode()


# Stack map frames (JVMS 4.7.4) in the Code attribute: #8 "StackMapTable", #10 the Class java/util/HexFormat, #11 a String entry.
STACK_MAP_POOL = [utf8_entry("StackMapTable"), utf8_entry("java/util/HexFormat"), b"\x07\x00\x09", b"\x08\x00\x01"]
OLD, NEW = b"\x07\x00\x04", b"\x07\x00\x0a"  # Object_variable_info of java/lang/Object and of java/util/HexFormat
# Every frame type and every verification type without a class, so a wrong length for any of them misreads the frame after it.
PLAIN_FRAMES = [
    b"\x00",
    b"\x3f",
    b"\x40" + OLD,
    b"\x7f\x01",
    b"\xf7\x00\x01\x08\x00\x00",
    b"\xf8\x00\x02",
    b"\xfa\x00\x02",
    b"\xfb\x00\x03",
    b"\xfc\x00\x04\x02",
    b"\xfe\x00\x05\x04\x03" + OLD,
    b"\xff\x00\x06\x00\x08\x00\x01\x02\x03\x04\x05\x06\x08\x00\x01\x00\x01" + OLD,
]
# Type annotations (JVMS 4.7.20): #8 the attribute name, #9 "Ljava/util/HexFormat;", #10 "Ljava/lang/Object;". target_info per target type.
TARGETS = {
    0x00: b"\x07",
    0x01: b"\x07",
    0x10: b"\xff\xff",
    0x11: b"\x07\x07",
    0x12: b"\x07\x07",
    0x13: b"",
    0x14: b"",
    0x15: b"",
    0x16: b"\x07",
    0x17: b"\x00\x07",
    0x40: b"\x00\x02" + b"\x07" * 12,
    0x41: b"\x00\x01" + b"\x07" * 6,
    0x42: b"\x00\x07",
    **{t: b"\x00\x07" for t in range(0x43, 0x47)},
    **{t: b"\x00\x07\x07" for t in range(0x47, 0x4C)},
}


class CheckerTest(unittest.TestCase):
    tmp: tempfile.TemporaryDirectory[str]
    src: str
    out: str
    api: str

    @classmethod
    def setUpClass(cls) -> None:
        cls.tmp = tempfile.TemporaryDirectory()
        cls.src, cls.out = (os.path.join(cls.tmp.name, d) for d in ("src", "classes"))
        os.makedirs(cls.src)
        os.makedirs(cls.out)
        for name, text in SOURCES.items():
            with open(os.path.join(cls.src, name + ".java"), "w", encoding="utf-8") as f:
                f.write(text)
        javac = subprocess.run(
            ["javac", "--release", "17", "-d", cls.out, *(os.path.join(cls.src, n + ".java") for n in SOURCES)],
            capture_output=True,
            text=True,
        )
        assert javac.returncode == 0, javac.stdout + javac.stderr
        cls.api = os.path.join(cls.tmp.name, "api-versions.xml")
        with open(cls.api, "w", encoding="utf-8") as f:
            f.write(API)

    @classmethod
    def tearDownClass(cls) -> None:
        cls.tmp.cleanup()

    def check(self, name: str, min_sdk: str = "26", api: str | None = None) -> tuple[int, str]:
        return run("--api-versions", api or self.api, "--min-sdk", min_sdk, os.path.join(self.out, name + ".class"))

    def test_stream_to_list_fails(self) -> None:
        rc, out = self.check("StreamToList")
        self.assertEqual(rc, 1, out)
        self.assertIn("java/util/stream/Stream.toList()Ljava/util/List;", out)
        self.assertIn("API 34", out)

    def test_require_non_null_else_fails(self) -> None:
        rc, out = self.check("NonNullElse")
        self.assertEqual(rc, 1, out)
        self.assertIn("java/util/Objects.requireNonNullElse", out)
        self.assertIn("API 30", out)

    def test_api_26_calls_pass_lambda_and_string_concat_included(self) -> None:
        # The class has an invokedynamic lambda and string concatenation: their bootstrap methods are desugared by D8, not checked.
        rc, out = self.check("Api26")
        self.assertEqual(rc, 0, out)

    def test_the_same_call_passes_when_min_sdk_is_high_enough(self) -> None:
        self.assertEqual(self.check("StreamToList", min_sdk="34")[0], 0)
        self.assertEqual(self.check("StreamToList", min_sdk="33")[0], 1)
        self.assertEqual(self.check("NonNullElse", min_sdk="30")[0], 0)
        self.assertEqual(self.check("NonNullElse", min_sdk="29")[0], 1)

    def test_member_inherited_from_an_older_interface_passes(self) -> None:
        self.assertEqual(self.check("InheritedOld")[0], 0)

    def test_member_inherited_from_a_newer_interface_member_fails(self) -> None:
        rc, out = self.check("InheritedNew")
        self.assertEqual(rc, 1, out)
        self.assertIn("toArray", out)
        self.assertIn("API 33", out)

    def test_field_newer_than_min_sdk_fails(self) -> None:
        rc, out = self.check("NewField")
        self.assertEqual(rc, 1, out)
        self.assertIn("java/lang/System.out", out)
        self.assertIn("API 30", out)

    def test_jdk_class_missing_from_the_android_api_fails(self) -> None:
        rc, out = self.check("NotInApi")
        self.assertEqual(rc, 1, out)
        self.assertIn("java/net/http/HttpClient", out)
        self.assertIn("not in the Android API", out)

    def test_member_missing_from_a_known_class_fails(self) -> None:
        rc, out = self.check("NoSuchMember")
        self.assertEqual(rc, 1, out)
        self.assertIn("describeConstable", out)
        self.assertIn("not in the Android API", out)

    def test_implemented_interface_missing_from_the_android_api_fails(self) -> None:
        rc, out = self.check("NewInterface")
        self.assertEqual(rc, 1, out)
        self.assertIn("java/util/random/RandomGenerator", out)

    def test_member_inherited_through_a_project_class_is_resolved(self) -> None:
        rc, out = run("--api-versions", self.api, "--min-sdk", "26", os.path.join(self.out, "InheritedProject.class"), os.path.join(self.out, "MyList.class"))
        self.assertEqual(rc, 1, out)
        self.assertIn("toArray", out)
        self.assertNotIn("stream", out)  # Collection.stream is API 24

    def test_member_removed_in_a_later_api_fails(self) -> None:
        # Android 16 removed Thread.suspend: the call compiles against JDK 17 and then throws NoSuchMethodError on API 36 and up.
        rc, out = self.check("Removed")
        self.assertEqual(rc, 1, out)
        self.assertIn("java/lang/Thread.suspend()V", out)
        self.assertIn("removed in API 36", out)

    def test_class_and_parent_edge_removed_in_a_later_api_fail(self) -> None:
        for label, old, new, fixture in (
            ("class", '<class name="java/time/LocalDate" since="26">', '<class name="java/time/LocalDate" since="26" removed="30">', "Api26"),
            ("edge", '<implements name="java/util/Collection"/>', '<implements name="java/util/Collection" removed="30"/>', "InheritedOld"),
        ):
            with self.subTest(label=label):
                self.assertIn(old, API)
                api = os.path.join(self.tmp.name, f"api-removed-{label}.xml")
                with open(api, "w", encoding="utf-8") as f:
                    f.write(API.replace(old, new))
                rc, out = self.check(fixture, api=api)
                self.assertEqual(rc, 1, out)
                self.assertIn("removed in API 30", out)

    def test_an_unreadable_removed_fails_closed(self) -> None:
        api = os.path.join(self.tmp.name, "api-bad-removed.xml")
        with open(api, "w", encoding="utf-8") as f:
            f.write(API.replace('removed="36"', 'removed="later"'))
        rc, out = self.check("Api26", api=api)
        self.assertEqual(rc, 2, out)
        self.assertIn("removed", out)

    def test_array_clone_is_not_an_unknown_class(self) -> None:
        self.assertEqual(self.check("ArrayClone")[0], 0)

    def test_a_directory_is_scanned_recursively_and_reports_every_class(self) -> None:
        rc, out = run("--api-versions", self.api, "--min-sdk", "26", self.out)
        self.assertEqual(rc, 1, out)
        for needle in ("Stream.toList", "requireNonNullElse", "HttpClient"):
            self.assertIn(needle, out)
        self.assertNotIn("Api26.f", out)

    def test_whole_number_levels_with_a_minor_part(self) -> None:
        for since, expected in (("26", 0), ("27", 1), ("26.1", 1), ("37.0", 1), ("25.9", 0)):
            with self.subTest(since=since):
                api = os.path.join(self.tmp.name, f"api-{since}.xml")
                with open(api, "w", encoding="utf-8") as f:
                    f.write(
                        API.replace(
                            'requireNonNullElse(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;" since="30"',
                            f'requireNonNullElse(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;" since="{since}"',
                        )
                    )
                self.assertEqual(self.check("NonNullElse", api=api)[0], expected)

    def test_an_unreadable_since_fails_closed(self) -> None:
        api = os.path.join(self.tmp.name, "api-bad-since.xml")
        with open(api, "w", encoding="utf-8") as f:
            f.write(API.replace('since="30"/>\n\t</class>\n\t<class name="java/util/stream', 'since="soon"/>\n\t</class>\n\t<class name="java/util/stream'))
        rc, out = self.check("Api26", api=api)
        self.assertEqual(rc, 2, out)
        self.assertIn("since", out)

    def test_missing_api_versions_file_fails_closed(self) -> None:
        rc, out = self.check("Api26", api=os.path.join(self.tmp.name, "nope", "api-versions.xml"))
        self.assertEqual(rc, 2, out)
        self.assertIn("api-versions.xml", out)

    def test_empty_malformed_or_truncated_api_versions_file_fails_closed(self) -> None:
        for label, text in (
            ("empty", ""),
            ("not-xml", "this is not xml"),
            ("wrong-root", "<foo><class name='java/lang/Object' since='1'/></foo>"),
            ("no-anchor-classes", '<api version="4"><class name="android/Manifest" since="1"/></api>'),
            ("truncated", API[: len(API) // 2]),
        ):
            with self.subTest(label=label):
                api = os.path.join(self.tmp.name, f"api-{label}.xml")
                with open(api, "w", encoding="utf-8") as f:
                    f.write(text)
                rc, out = self.check("Api26", api=api)
                self.assertEqual(rc, 2, out)

    def test_no_class_files_fails_closed(self) -> None:
        empty = os.path.join(self.tmp.name, "empty-dir")
        os.makedirs(empty, exist_ok=True)
        rc, out = run("--api-versions", self.api, "--min-sdk", "26", empty)
        self.assertEqual(rc, 2, out)
        self.assertIn("no class files", out)
        rc, out = run("--api-versions", self.api, "--min-sdk", "26", os.path.join(self.tmp.name, "does-not-exist"))
        self.assertEqual(rc, 2, out)

    def test_corrupt_class_file_fails_closed(self) -> None:
        with open(os.path.join(self.out, "Api26.class"), "rb") as f:
            good = f.read()
        for label, data in (("bad-magic", b"NOTACLASS" * 8), ("truncated", good[:60])):
            with self.subTest(label=label):
                bad = os.path.join(self.tmp.name, f"{label}.class")
                with open(bad, "wb") as f:
                    f.write(data)
                rc, out = run("--api-versions", self.api, "--min-sdk", "26", bad)
                self.assertEqual(rc, 2, out)

    def assert_class_violation(self, name: str, cls: str = "java/util/HexFormat", api: str = "API 34", min_sdk: str = "26") -> str:
        rc, out = self.check(name, min_sdk=min_sdk)
        self.assertEqual(rc, 1, out)
        self.assertIn(cls, out)
        self.assertIn(api, out)
        return out

    def test_class_only_used_as_a_class_literal_fails(self) -> None:
        out = self.assert_class_violation("ClassLiteralNew")
        self.assertIn("ClassLiteralNew: class java/util/HexFormat requires API 34 (minSdk 26)", out)

    def test_class_literal_of_a_class_missing_from_the_android_api_fails(self) -> None:
        self.assert_class_violation("ClassLiteralNotInApi", cls="java/net/http/HttpClient", api="not in the Android API")

    def test_checkcast_instanceof_and_catch_targets_fail(self) -> None:
        for name in ("CheckcastNew", "InstanceofNew"):
            with self.subTest(name=name):
                self.assert_class_violation(name)
        self.assert_class_violation("CatchNew", cls="java/io/UncheckedIOException")

    def test_array_element_types_are_looked_up(self) -> None:
        for name in ("AnewarrayNew", "CheckcastArrayNew", "MultiNew"):  # anewarray, checkcast [[Ljava/util/HexFormat;, multianewarray
            with self.subTest(name=name):
                self.assert_class_violation(name)

    def test_annotation_types_fail(self) -> None:
        self.assert_class_violation("AnnotationNew", cls="java/lang/FunctionalInterface")

    def test_class_values_inside_annotations_fail_in_every_position(self) -> None:
        # Holder has class retention (RuntimeInvisibleAnnotations); the class value is a descriptor, not a constant pool Class entry.
        names = ("AnnotationOnClass", "AnnotationOnField", "AnnotationOnMethod", "AnnotationOnParameter", "AnnotationNested", "AnnotationArray")
        for name in (*names, "AnnotationDefault", "ParamVisible"):
            with self.subTest(name=name):
                self.assert_class_violation(name)

    def test_enum_type_of_an_annotation_value_is_looked_up(self) -> None:
        api = os.path.join(self.tmp.name, "api-state.xml")
        with open(api, "w", encoding="utf-8") as f:
            f.write(API.replace('<class name="java/lang/Thread$State" since="1">', '<class name="java/lang/Thread$State" since="30">'))
        rc, out = self.check("AnnotationEnumValue", api=api)
        self.assertEqual(rc, 1, out)
        self.assertIn("java/lang/Thread$State requires API 30", out)

    def test_old_classes_in_every_position_pass(self) -> None:
        for name in ("ClassRefsOld", "AnnotationOldTypes", "AnnotationEnumValue", "Api26", "Holder", "VisibleHolder"):
            with self.subTest(name=name):
                rc, out = self.check(name)
                self.assertEqual(rc, 0, out)

    def test_class_references_pass_when_min_sdk_is_high_enough(self) -> None:
        names = ("ClassLiteralNew", "CheckcastNew", "InstanceofNew", "CatchNew", "AnewarrayNew", "CheckcastArrayNew")
        for name in (*names, "AnnotationNew", "AnnotationOnParameter", "ParamVisible", "MultiNew"):
            with self.subTest(name=name):
                self.assertEqual(self.check(name, min_sdk="34")[0], 0)

    def test_class_removed_in_a_later_api_fails_as_a_missing_class(self) -> None:
        api = os.path.join(self.tmp.name, "api-class-removed.xml")
        with open(api, "w", encoding="utf-8") as f:
            f.write(API.replace('<class name="java/util/HexFormat" since="34">', '<class name="java/util/HexFormat" since="34" removed="36">'))
        rc, out = self.check("ClassLiteralNew", min_sdk="34", api=api)
        self.assertEqual(rc, 1, out)
        self.assertIn("class java/util/HexFormat was removed in API 36", out)
        self.assertIn("NoClassDefFoundError", out)

    def test_the_bytecode_walk_steps_over_switches_wide_and_ldc_w(self) -> None:
        names = [f"Switch{kind}{pad}" for kind in ("Table", "Lookup") for pad in range(4)] + ["WideLocals", "WideIncrement", "LdcWide"]
        for name in names:
            with self.subTest(name=name):
                self.assert_class_violation(name)

    def test_bytecode_that_cannot_be_walked_fails_closed(self) -> None:
        for label, code in (
            ("unknown-opcode", b"\xca\xb1"),
            ("truncated-operand", b"\x12"),
            ("truncated-switch", b"\xaa\x00\x00"),
            ("ldc-outside-the-pool", b"\x12\x63\xb1"),
            ("checkcast-outside-the-pool", b"\xc0\x00\x63\xb1"),
            ("tableswitch-high-below-low", b"\xaa\x00\x00\x00" + (0).to_bytes(4, "big") + (5).to_bytes(4, "big") + (0).to_bytes(4, "big")),
            ("lookupswitch-negative-pairs", b"\xab\x00\x00\x00" + (0).to_bytes(4, "big") + (-1).to_bytes(4, "big", signed=True)),
            ("unknown-wide-opcode", b"\xc4\x57\x00\x01\xb1"),
        ):
            with self.subTest(label=label):
                path = os.path.join(self.tmp.name, f"{label}.class")
                with open(path, "wb") as f:
                    f.write(synthetic_class(code))
                rc, out = run("--api-versions", self.api, "--min-sdk", "26", path)
                self.assertEqual(rc, 2, out)

    def test_a_name_index_that_is_not_a_utf8_entry_fails_closed(self) -> None:
        # Constant pool #8 is a Class entry pointing at #2 (a Class, not a Utf8): every use of it as a name must exit 2, not crash.
        deep = b"\x00\x09\x00\x00"  # annotation of type #9 ("LA;") without pairs
        for _ in range(2000):
            deep = b"\x00\x09\x00\x01\x00\x09@" + deep  # one pair whose value is the next nested annotation
        annotations = (utf8_entry("RuntimeVisibleAnnotations"), utf8_entry("LA;"))
        cases = {
            "checkcast": synthetic_class(b"\xc0\x00\x08\xb1", extra_pool=[b"\x07\x00\x02"]),
            "ldc": synthetic_class(b"\x12\x08\x57\xb1", extra_pool=[b"\x07\x00\x02"]),
            "catch-type": synthetic_class(catch_type=8, extra_pool=[b"\x07\x00\x02"]),
            "annotation-type": synthetic_class(extra_pool=[utf8_entry("RuntimeVisibleAnnotations")], attributes=[(8, b"\x00\x01\x00\x02\x00\x00")]),
            "attribute-name": synthetic_class(extra_pool=[b"\x07\x00\x02"], attributes=[(8, b"")]),
            "annotation-nested-too-deep": synthetic_class(extra_pool=annotations, attributes=[(8, b"\x00\x01" + deep)]),
        }
        for label, data in cases.items():
            with self.subTest(label=label):
                path = os.path.join(self.tmp.name, f"pool-{label}.class")
                with open(path, "wb") as f:
                    f.write(data)
                rc, out = run("--api-versions", self.api, "--min-sdk", "26", path)
                self.assertEqual(rc, 2, out)
                self.assertNotIn("Traceback", out)

    def test_an_instruction_or_catch_type_naming_a_constant_that_is_not_a_class_fails_closed(self) -> None:
        # Constant pool #8 is a String entry (a Utf8 index, like a class name): reading it as a class would pass corrupt bytecode.
        string_entry = b"\x08\x00\x01"
        cases = {
            "checkcast": synthetic_class(b"\xc0\x00\x08\xb1", extra_pool=[string_entry]),
            "catch-type": synthetic_class(catch_type=8, extra_pool=[string_entry]),
        }
        for label, data in cases.items():
            with self.subTest(label=label):
                path = os.path.join(self.tmp.name, f"not-a-class-{label}.class")
                with open(path, "wb") as f:
                    f.write(data)
                rc, out = run("--api-versions", self.api, "--min-sdk", "26", path)
                self.assertEqual(rc, 2, out)
                self.assertIn("not a class", out)

    def test_a_member_reference_without_a_class_fails_closed(self) -> None:
        # A Fieldref, Methodref or InterfaceMethodref with class index 0 names no owner: exit 2, not a crash that reads as a violation.
        name_and_type = b"\x0c\x00\x05\x00\x06"  # pool #9: the name #5 "f" and the descriptor #6 "()V"
        for tag in (9, 10, 11):
            with self.subTest(tag=tag):
                path = os.path.join(self.tmp.name, f"no-owner-{tag}.class")
                with open(path, "wb") as f:
                    f.write(synthetic_class(extra_pool=[bytes([tag]) + b"\x00\x00\x00\x09", name_and_type]))
                rc, out = run("--api-versions", self.api, "--min-sdk", "26", path)
                self.assertEqual(rc, 2, out)
                self.assertNotIn("Traceback", out)
                self.assertIn("names no class", out)

    def test_a_minimal_synthetic_class_with_a_class_handler_passes(self) -> None:
        # ldc of the class constant #2 (Synth itself) then return: nothing above minSdk, so the walk above fails only for its own reason.
        path = os.path.join(self.tmp.name, "minimal.class")
        with open(path, "wb") as f:
            f.write(synthetic_class(b"\x12\x02\x57\xb1", catch_type=2))
        rc, out = run("--api-versions", self.api, "--min-sdk", "26", path)
        self.assertEqual(rc, 0, out)

    def run_class(self, label: str, data: bytes) -> tuple[int, str]:
        path = os.path.join(self.tmp.name, f"synthetic-{label}.class")
        with open(path, "wb") as f:
            f.write(data)
        return run("--api-versions", self.api, "--min-sdk", "26", path)

    def test_classes_named_only_in_descriptors_fail(self) -> None:
        names = ("DescriptorField", "DescriptorArrayField", "DescriptorParameter", "DescriptorReturn", "DescriptorMethodRef", "DescriptorFieldRef")
        for name in names:
            with self.subTest(name=name):
                self.assert_class_violation(name)

    def test_classes_named_only_in_signatures_fail(self) -> None:
        names = ("SignatureField", "SignatureSuperclass", "SignatureBound", "SignatureInterfaceBound", "SignatureWildcard", "SignatureInner")
        for name in names:
            with self.subTest(name=name):
                self.assert_class_violation(name)

    def test_class_named_only_in_a_throws_clause_fails(self) -> None:
        self.assert_class_violation("ThrowsClause", cls="java/io/UncheckedIOException")

    def test_class_values_of_type_annotations_fail_on_fields_methods_and_code(self) -> None:
        for name in ("TypeAnnotationField", "TypeAnnotationMethod", "TypeAnnotationCode"):
            with self.subTest(name=name):
                self.assert_class_violation(name)

    def test_old_types_in_descriptors_signatures_throws_and_type_annotations_pass(self) -> None:
        for name in ("SignaturesOld", "TypeAnnotationsOld", "TypeUse", "Outer", "Outer$In"):
            with self.subTest(name=name):
                rc, out = self.check(name)
                self.assertEqual(rc, 0, out)
        names = ("DescriptorField", "DescriptorMethodRef", "SignatureInner", "ThrowsClause", "TypeAnnotationCode", "Sink")
        for name in names:
            with self.subTest(name=name, min_sdk="34"):
                self.assertEqual(self.check(name, min_sdk="34")[0], 0)

    def test_signatures_name_classes_in_every_grammar_position(self) -> None:
        # The class attribute Signature is #9; the checker reads it whatever the attribute's owner, so one slot covers every grammar rule.
        hex_format, missing = "class java/util/HexFormat requires API 34", "is not in the Android API (api-versions.xml lists no such class)"
        for sig, expected in (
            ("<T:Ljava/lang/Object;>Ljava/lang/Object;Ljava/util/List<-Ljava/util/HexFormat;>;", hex_format),  # super wildcard, interface
            ("<T::Ljava/util/List<*>;:Ljava/util/HexFormat;>Ljava/lang/Object;", hex_format),  # second interface bound
            ("Ljava/util/List<[[Ljava/util/HexFormat;>;", hex_format),  # array type argument
            ("<E:Ljava/lang/RuntimeException;>(TE;[I)V^TE;^Ljava/util/HexFormat;", hex_format),  # throws signature
            ("LOuter<Ljava/lang/String;>.In<+Ljava/util/HexFormat;>;", hex_format),  # a type argument of an inner class
            ("Ljava/util/HexFormat<TT;>.In;", hex_format),  # the outer class of an inner class suffix
            ("Ljava/util/List<TT;>.Gone<TT;>;", f"class java/util/List$Gone {missing}"),  # the inner class itself: Outer$Inner
            ("<T:Ljava/lang/Object;U::Ljava/lang/Runnable;>(TT;TU;)TT;", None),
            ("Ljava/util/List<*>;", None),
        ):
            with self.subTest(sig=sig):
                rc, out = self.run_class("signature", synthetic_class(extra_pool=[utf8_entry("Signature"), utf8_entry(sig)], attributes=[(8, b"\x00\x09")]))
                self.assertEqual(rc, 1 if expected else 0, out)
                if expected:
                    self.assertIn(f"Synth: {expected}", out)

    def test_an_unreadable_signature_fails_closed(self) -> None:
        for sig in (
            "",
            "Ljava/util/HexFormat",
            "L;",
            "Q",
            "Ljava/util/List<>;",
            "Ljava/lang/Object;junk",
            "TT",
            "()",
            "(V)V",
            "()V^I",
            "<>Ljava/lang/Object;",
            "<T>Ljava/lang/Object;",
            "Ljava/util/List<Ljava/lang/String;",
            "LOuter<TT;>.;",
            "Ljava/util/List<+>;",
        ):
            with self.subTest(sig=sig):
                rc, out = self.run_class("bad-signature", synthetic_class(extra_pool=[utf8_entry("Signature"), utf8_entry(sig)], attributes=[(8, b"\x00\x09")]))
                self.assertEqual(rc, 2, out)
                self.assertIn("signature", out)
                self.assertNotIn("Traceback", out)
        not_utf8 = synthetic_class(extra_pool=[utf8_entry("Signature"), b"\x07\x00\x01"], attributes=[(8, b"\x00\x09")])
        self.assertEqual(self.run_class("signature-not-utf8", not_utf8)[0], 2)

    # A Fieldref (Synth.x), a MethodType, a Dynamic and an InvokeDynamic entry (#11), each with the descriptor #9 through NameAndType #10.
    DESCRIPTOR_ENTRIES = (
        ("fieldref", b"\x09\x00\x02\x00\x0a"),
        ("methodtype", b"\x10\x00\x09"),
        ("dynamic", b"\x11\x00\x00\x00\x0a"),
        ("invokedynamic", b"\x12\x00\x00\x00\x0a"),
    )

    def test_classes_named_in_reference_method_type_and_call_site_descriptors_fail(self) -> None:
        for kind, entry in self.DESCRIPTOR_ENTRIES:
            for desc in ("Ljava/util/HexFormat;", "(I[Ljava/util/HexFormat;)V"):
                with self.subTest(kind=kind, desc=desc):
                    pool = [utf8_entry("x"), utf8_entry(desc), b"\x0c\x00\x08\x00\x09", entry]
                    rc, out = self.run_class("descriptor", synthetic_class(extra_pool=pool))
                    self.assertEqual(rc, 1, out)
                    self.assertIn("Synth: class java/util/HexFormat requires API 34", out)

    def test_an_unreadable_descriptor_fails_closed(self) -> None:
        for desc in ("", "Lbad", "L;", "Ljava/util/List<TT;>;", "TT;", "V", "II", "(V)V", "()", "(I", "[", "Q"):
            for kind, entry in self.DESCRIPTOR_ENTRIES:
                with self.subTest(desc=desc, kind=kind):
                    pool = [utf8_entry("x"), utf8_entry(desc), b"\x0c\x00\x08\x00\x09", entry]
                    rc, out = self.run_class("bad-descriptor", synthetic_class(extra_pool=pool))
                    self.assertEqual(rc, 2, out)
                    self.assertIn("descriptor", out)
                    self.assertNotIn("Traceback", out)

    def test_an_attribute_with_bytes_left_over_fails_closed(self) -> None:
        # Each attribute the checker reads must end where its length says: left-over bytes mean a misread, which could hide a class.
        for label, data in (
            ("signature", synthetic_class(extra_pool=[utf8_entry("Signature"), utf8_entry("Ljava/lang/Object;")], attributes=[(8, b"\x00\x09\x00")])),
            ("exceptions", synthetic_class(extra_pool=[utf8_entry("Exceptions")], attributes=[(8, b"\x00\x01\x00\x04\x00")])),
            ("stack-map", synthetic_class(extra_pool=STACK_MAP_POOL, code_attributes=[(8, b"\x00\x01\x00\x00")])),
            ("type-annotation", self.type_annotations("RuntimeVisibleTypeAnnotations", b"\x13\x00\x00\x0a\x00\x00\x00")),
            (
                "annotation",
                synthetic_class(
                    extra_pool=[utf8_entry("RuntimeVisibleAnnotations"), utf8_entry("LA;")],
                    attributes=[(8, b"\x00\x01\x00\x09\x00\x00\x00")],
                ),
            ),
            ("code", synthetic_class(code_tail=b"\x00")),
        ):
            with self.subTest(label=label):
                rc, out = self.run_class("left-over", data)
                self.assertEqual(rc, 2, out)
                self.assertIn("left over", out)

    def test_a_throws_entry_that_is_not_a_class_fails_closed(self) -> None:
        data = synthetic_class(extra_pool=[utf8_entry("Exceptions"), b"\x08\x00\x01"], attributes=[(8, b"\x00\x01\x00\x09")])
        rc, out = self.run_class("throws-not-a-class", data)
        self.assertEqual(rc, 2, out)
        self.assertIn("not a class", out)

    def stack_map(self, *frames: bytes) -> bytes:
        table = len(frames).to_bytes(2, "big") + b"".join(frames)
        return synthetic_class(extra_pool=STACK_MAP_POOL, code_attributes=[(8, table)])

    def test_classes_in_stack_map_frames_fail_in_every_frame_type(self) -> None:
        rc, out = self.run_class("stack-map-plain", self.stack_map(*PLAIN_FRAMES))
        self.assertEqual(rc, 0, out)
        for label, frame in (
            ("same-locals-1-stack-item", b"\x41" + NEW),
            ("same-locals-1-stack-item-extended", b"\xf7\x00\x01" + NEW),
            ("append", b"\xfd\x00\x01\x01" + NEW),
            ("full-frame-local", b"\xff\x00\x01\x00\x02\x01" + NEW + b"\x00\x00"),
            ("full-frame-stack", b"\xff\x00\x01\x00\x00\x00\x02\x06" + NEW),
            ("array-type", None),
        ):
            with self.subTest(label=label):
                if frame is None:  # an Object_variable_info whose class is an array type: its element type is looked up
                    pool = [*STACK_MAP_POOL[:1], utf8_entry("[[Ljava/util/HexFormat;"), *STACK_MAP_POOL[2:]]
                    data = synthetic_class(extra_pool=pool, code_attributes=[(8, b"\x00\x01\x41" + NEW)])
                else:
                    data = self.stack_map(*PLAIN_FRAMES, frame)
                rc, out = self.run_class("stack-map", data)
                self.assertEqual(rc, 1, out)
                self.assertIn("class java/util/HexFormat requires API 34", out)

    def test_a_stack_map_that_cannot_be_read_fails_closed(self) -> None:
        for label, frames in (
            ("reserved-frame-type", [b"\x80"]),
            ("last-reserved-frame-type", [b"\xf6"]),
            ("unknown-verification-type", [b"\x40\x09"]),
            ("truncated-frame", [b"\xff\x00\x01\x00\x02\x01"]),
            ("object-outside-the-pool", [b"\x40\x07\x00\x63"]),
        ):
            with self.subTest(label=label):
                rc, out = self.run_class("bad-stack-map", self.stack_map(*frames))
                self.assertEqual(rc, 2, out)
                self.assertNotIn("Traceback", out)
        rc, out = self.run_class("stack-map-not-a-class", self.stack_map(b"\x40\x07\x00\x0b"))
        self.assertEqual(rc, 2, out)
        self.assertIn("not a class", out)
        truncated = synthetic_class(extra_pool=STACK_MAP_POOL, code_attributes=[(8, b"\x00\x02\x00")])  # two frames, one present
        self.assertEqual(self.run_class("stack-map-short", truncated)[0], 2)

    def type_annotations(self, name: str, *entries: bytes) -> bytes:
        pool = [utf8_entry(name), utf8_entry("Ljava/util/HexFormat;"), utf8_entry("Ljava/lang/Object;")]
        return synthetic_class(extra_pool=pool, attributes=[(8, len(entries).to_bytes(2, "big") + b"".join(entries))])

    def test_type_annotations_are_read_for_every_target_type(self) -> None:
        # The target under test (with a two-step type path) comes first and names Object; a field annotation naming HexFormat follows,
        # so a wrong target_info length misreads the second one.
        for name in ("RuntimeVisibleTypeAnnotations", "RuntimeInvisibleTypeAnnotations"):
            for target, info in TARGETS.items():
                with self.subTest(name=name, target=hex(target)):
                    first = bytes([target]) + info + b"\x02\x03\x00\x00\x00" + b"\x00\x0a\x00\x00"
                    rc, out = self.run_class("type-annotation", self.type_annotations(name, first, b"\x13\x00\x00\x09\x00\x00"))
                    self.assertEqual(rc, 1, out)
                    self.assertIn("class java/util/HexFormat requires API 34", out)
                    old = self.type_annotations(name, first)
                    self.assertEqual(self.run_class("type-annotation-old", old)[0], 0)

    def test_a_type_annotation_that_cannot_be_read_fails_closed(self) -> None:
        for label, entry in (
            ("unknown-target-type", b"\x18\x00\x00\x0a\x00\x00"),
            ("unknown-code-target-type", b"\x4c\x00\x00\x00\x00\x0a\x00\x00"),
            ("truncated-localvar-table", b"\x40\x00\x05\x00\x00\x00\x00\x00\x00\x00"),
            ("truncated-type-path", b"\x13\x05\x00\x00"),
            ("type-not-utf8", b"\x13\x00\x00\x02\x00\x00"),
        ):
            with self.subTest(label=label):
                rc, out = self.run_class("bad-type-annotation", self.type_annotations("RuntimeVisibleTypeAnnotations", entry))
                self.assertEqual(rc, 2, out)
                self.assertNotIn("Traceback", out)

    def test_usage_errors_fail_closed(self) -> None:
        self.assertEqual(run("--api-versions", self.api, self.out)[0], 2)  # no --min-sdk
        self.assertEqual(run("--min-sdk", "26", self.out)[0], 2)  # no --api-versions
        self.assertEqual(run("--api-versions", self.api, "--min-sdk", "twenty-six", self.out)[0], 2)
        self.assertEqual(run("--api-versions", self.api, "--min-sdk", "26")[0], 2)  # no paths


def read(*parts: str) -> str:
    with open(os.path.join(ROOT, *parts), encoding="utf-8") as f:
        return f.read()


class WiringTest(unittest.TestCase):
    """Without this wiring a green verify.sh or CI would not mean the check ran."""

    def test_verify_sh_runs_the_unit_tests_and_the_gradle_check(self) -> None:
        verify = read("scripts", "verify.sh")
        for line in (
            r"step java-api-level-tests python3 -I scripts/test_check_java_api_level\.py",
            r"step java-api-level gradle checkJavaApiLevel",
        ):
            self.assertRegex(verify, rf"(?m)^{line}\s*$")

    def test_ci_runs_the_unit_tests_and_the_gradle_check(self) -> None:
        ci = ci_jobs.expand(read(".github", "workflows", "ci.yml"))
        self.assertRegex(ci, r"(?m)^\s*run: python3 -I scripts/test_check_java_api_level\.py\s*$")
        self.assertRegex(ci, r"(?m)^\s*run: \./gradlew -q --console=plain checkJavaApiLevel\s*$")

    def test_the_gradle_gate_self_test_runs_when_its_inputs_change(self) -> None:
        scope = read("scripts", "ci_scope.py")
        self.assertRegex(scope, r"SELFTESTS = \([^)]*scripts/test_java_api_level_gate\.py")
        self.assertRegex(scope, r"RUN_FILES = \{[^}]*scripts/test_java_api_level_gate\.py")
        self.assertRegex(scope, r"RUN_FILES = \{[^}]*scripts/check_java_api_level\.py")
        self.assertIn("test_java_api_level_gate.py", read("scripts", "verify.sh"))

    def test_the_gradle_task_checks_the_jvm_modules_against_min_sdk_from_the_app(self) -> None:
        # M1-68 part B3: each JVM library module's own task (build-logic), fed by the app through a consumable configuration.
        checks = re.sub(r"(?m)^\s*//.*$", "", read("build-logic", "src", "main", "kotlin", "ModuleChecks.kt"))
        self.assertRegex(checks, r'tasks\.register<Exec>\("checkJavaApiLevel"\)')
        self.assertIn("check_java_api_level.py", checks)
        self.assertRegex(checks, r"api-versions\.xml")
        self.assertRegex(checks, r"minSdk")
        self.assertNotIn("checkJavaApiLevel", re.sub(r"(?m)^\s*//.*$", "", read("build.gradle.kts")))


if __name__ == "__main__":
    unittest.main()
