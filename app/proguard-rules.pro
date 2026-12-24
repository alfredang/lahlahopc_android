# Room entities/DAOs are accessed via generated code; defaults from AGP + the Room
# consumer rules are sufficient. No extra keep rules needed.

# The Anthropic Java SDK brings opentelemetry-api, whose classes carry a compile-time-only
# annotation (AutoValue) that is not on the runtime classpath. Nothing calls it at run time.
-dontwarn com.google.auto.value.AutoValue
