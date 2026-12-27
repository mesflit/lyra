# Lyra Design System

## Palette & Contrast

Lyra ships with four themes built directly on programmatic `GradientDrawable` and `RippleDrawable` surfaces:

| Token | AMOLED Pure Black | Dark | Light |
| :--- | :--- | :--- | :--- |
| Background (`bg`) | `#000000` | `#0D1117` | `#F7F8FA` |
| Surface (`surface`) | `#0B0D12` | `#151B24` | `#FFFFFF` |
| Elevated (`surfaceElevated`) | `#141822` | `#1D2532` | `#EFF2F7` |
| Border (`border`) | `#1E2433` | `#283244` | `#DCE2EC` |
| Primary Text | `#F5F7FA` | `#F3F6FA` | `#111827` |
| Secondary Text | `#98A4B8` | `#9AA7BC` | `#4B5563` |
| YouTube Accent | `#FF2D55` | `#FF2D55` | `#E11D48` |
| Music Accent | `#A855F7` | `#A855F7` | `#7C3AED` |
| Shield Accent | `#34D399` | `#34D399` | `#059669` |

## Layout Rules

- **Compact Bottom Switcher (52dp)**: Houses YouTube and YouTube Music mode pills alongside Audio-Only, Quick Controls, and Settings buttons (40–44dp touch targets). Auto-hides during fullscreen video and Picture-in-Picture.
- **Zero XML Layout Bloat**: All native screens (`MainActivity`, `SettingsActivity`, `AboutActivity`) are constructed programmatically using pure Android Platform Views, keeping the compiled APK well under 200 KB.
- **Edge-to-Edge Safe Insets**: System bars and display cutouts are respected via `WindowInsets` listeners across API 24–35.
