# Optional annotation classes referenced by transitive crypto libraries.
# Safe to ignore during shrinking; no runtime behavior dependency.
-dontwarn javax.annotation.Nullable
-dontwarn javax.annotation.concurrent.GuardedBy

# On-device model (Team 2): LlamaJni is resolved from native code by class and method name,
# so R8 must not rename or strip it.
-keep class com.mtolba.printerhubpro.brain.local.LlamaJni { *; }
