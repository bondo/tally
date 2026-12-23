# App-specific R8 rules. Libraries ship their own consumer rules.

# M2-178 (#540, ADR 0004): no R8 mapping is uploaded, so crash reports show the names in the APK: keep the source's names. The
# repository is public, so hiding them protects nothing. Shrinking and optimization stay on.
-dontobfuscate
