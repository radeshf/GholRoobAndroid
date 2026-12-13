# Keep the public API surface when the host app is minified.
-keep class com.pulsesweeper.PulseSweeper { *; }
-keep class com.pulsesweeper.PulseSweeperConfig { *; }
-keep interface com.pulsesweeper.PulseSweeperListener { *; }
-keep class com.pulsesweeper.GameResult { *; }
-keep class com.pulsesweeper.ui.PulseSweeperView { *; }
-keep class com.pulsesweeper.ui.PulseSweeperActivity
# Enum names travel through Intent/Bundle extras and the saved language, so keep them stable.
-keep class com.pulsesweeper.i18n.Language { *; }
-keep class com.pulsesweeper.core.Difficulty { *; }
