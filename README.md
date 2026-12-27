# SecondOS Keyboard

The keyboard of SecondOS, a de-Googled operating system for smartwatches built from AOSP. It picks the layout that fits the field:

- **QWERTY**: For text, with gesture typing, autocorrection and suggestions
- **T9**: For passwords and addresses, or for all text
- **Number pad**: For numbers and PINs

Touch and hold the space bar to move the cursor. The keyboard works in English and Polish.

Written in Kotlin, with screens in Jetpack Compose (Compose for Wear OS). It is a system app of the SecondOS image (`secondos-vendor`, `apps/keyboard`), signed with the platform key.

License: GPL-3.0 (`LICENSE`).
