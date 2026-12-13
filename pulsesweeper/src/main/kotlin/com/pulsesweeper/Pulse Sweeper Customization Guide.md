# Pulse Sweeper: Customization Guide

How to change the rules, the look and the saved data of the library without breaking anything. Every code snippet in the two worked examples was built, compiled and tested (43 unit tests pass). The ready-made patch `lock-section-mode.patch` contains exactly these changes.

## 1. What this guide covers

Two changes you asked for, explained step by step so you can adapt them:

1. **In Infinite mode, hitting a mine locks only that section** instead of ending the whole run.
2. **Draw a square on a locked section** that shows the status of the sections around it.

I read "other mode" as **Infinite mode**, because classic boards have no sections. Before the two examples there is a map of the code, a few ground rules and a table of one-line tweaks.

## 2. Map of the code

| File | What it owns | Open it when you want to... |
| --- | --- | --- |
| `core/InfiniteField.kt` | The endless map: mines, 8x8 sections, reveal / chord / flag, section completion, save format | change a **rule** |
| `core/ScoreKeeper.kt` | Points, combo, bonuses | change **scoring** |
| `ui/PulseSweeperView.kt` | Touch and keys, camera, HUD, menus, particles and sounds, autosave | change **what happens after an action**, add buttons |
| `ui/InfiniteBoardRenderer.kt` | Drawing the endless map: close-up tiles, zoomed-out overview, section frames | change **how the map looks** |
| `i18n/Strings.kt` | Every on-screen text in English and Persian | add or change **text** or a language |
| `data/InfiniteSession.kt`, `data/InfiniteStore.kt` | What is saved for a run, and where | change **saved data** |
| `fx/SoundFx.kt`, `ui/Theme.kt` | Synthesised sounds, colours | change **sound** or **colour** |
| `PulseSweeper.kt` | Public API: config, listener, result | give the host app a **new option or callback** |

## 3. Five ground rules

1. **Rules live in `core/`, never in the view.** `InfiniteField` has no Android code, so every rule can be unit-tested on a plain JVM in milliseconds.
2. **The view only reacts.** Rules return an `ActionResult`; the view looks at it and plays effects. If you find yourself writing game logic in `PulseSweeperView`, move it into the field.
3. **Anything you save needs a version bump.** Raise `VERSION` in `InfiniteField`, write the new data, and keep the reader accepting the old version so players do not lose their maps.
4. **All on-screen text goes through `Str`.** Never hard-code a string in a draw function; add an entry with both languages.
5. **Write a test with every change** and run `./gradlew :pulsesweeper:testDebugUnitTest`.

## 4. One-line tweaks

| I want to... | Change this |
| --- | --- |
| More or fewer mines | `InfiniteField.DEFAULT_DENSITY` (0.17). It is clamped to 0.05 to 0.40; below about 0.12 big openings get common (one action is capped at `FLOOD_CAP` = 6000 tiles) |
| Different points per section | `ScoreKeeper.SECTION_BONUS` (150, times the mode multiplier) |
| Infinite score multiplier | `INF_MULTIPLIER` in the view's companion object (2) |
| Zoom range and starting size | `INF_MIN_TILE_DP` (2.5), `INF_MAX_TILE_DP` (52), `INF_BASE_TILE_DP` (34) |
| When the map switches to the pixel overview | `InfiniteBoardRenderer.OVERVIEW_TILE_DP` (13) |
| How often it autosaves | `AUTOSAVE_SEC` (6) |
| Fling friction | the `exp(-4.5f * dt)` line in `updateCamera` |
| Hold time for a flag | `LONG_PRESS` (0.3 s) |
| Colours | `Theme.kt`; section frames use `Theme.TEAL`, the lock uses `Theme.ROSE` |
| Celebration length | `InfiniteBoardRenderer.COMPLETE_ANIM` (1.5 s) |
| A new sound | add an id and a branch in `SoundFx.synth()` |
| A new text | add an entry to the `Str` enum (see section 6, step 3) |

## 5. Example 1: a mine locks only its section

### 5.1 The behaviour

- Hitting a mine does **not** end the run. Only that 8x8 section is locked.
- A locked section is frozen: you cannot reveal, flag, unflag or chord inside it.
- Its mines are flagged for you, so the numbers around it stay consistent.
- The flood fill never enters a locked section, and a locked section can never become "complete".
- It is a **per-map rule**, saved with the map. The default is unchanged (a mine ends the run).

### 5.2 Step 1: the rule, in `core/InfiniteField.kt`

Add the switch and the per-section state:

```kotlin
class InfiniteField @JvmOverloads constructor(
    val seed: Long,
    density: Float = DEFAULT_DENSITY,
    val lockOnMine: Boolean = false,   // NEW
)

class Section internal constructor() {
    var revealed: Long = 0L ; internal set
    var flagged: Long = 0L ; internal set
    var complete: Boolean = false ; internal set
    var locked: Boolean = false ; internal set   // NEW
}
```

Add the locking itself. It reuses the bitmask trick `reveal` already uses (one bit per tile):

```kotlin
private fun lockSection(x: Int, y: Int): ActionResult {
    val sx = x shr 3
    val sy = y shr 3
    val s = sectionOrCreate(sx, sy)
    val mines = chunk(sx, sy).mines
    s.locked = true
    lockedSections++
    flagCount += java.lang.Long.bitCount(mines and s.flagged.inv())
    s.flagged = s.flagged or mines          // flag every mine of the section
    return ActionResult(exploded = true, explodedX = x, explodedY = y,
        locked = SectionRef(sx, sy))
}
```

Then hook it in at **five** places. Missing one is the usual bug:

| Where | Change |
| --- | --- |
| `reveal()` | return `NONE` if the tile is in a locked section; on a mine call `lockSection` when `lockOnMine`, otherwise `explode` as before |
| `chord()` | return `NONE` if the number is in a locked section; skip hidden neighbours in locked sections; a chord that hits a mine also calls `lockSection` |
| `toggleFlag()` | return 0 for locked sections (same line that already protects completed sections) |
| `canOpen()` | add `&& !isTileLocked(x, y)` so the flood fill stays out |
| `finishAction()` | `if (s.complete \|\| s.locked) continue` so a locked section never completes |

Also add a read-only status. Example 2 uses it:

```kotlin
enum class SectionStatus { UNTOUCHED, IN_PROGRESS, COMPLETE, LOCKED }

fun sectionStatus(sx: Int, sy: Int): SectionStatus {
    val s = section(sx, sy) ?: return SectionStatus.UNTOUCHED
    return when {
        s.locked -> SectionStatus.LOCKED
        s.complete -> SectionStatus.COMPLETE
        s.revealed != 0L || s.flagged != 0L -> SectionStatus.IN_PROGRESS
        else -> SectionStatus.UNTOUCHED
    }
}
```

### 5.3 Step 2: the save format (version 1 to 2)

A locked section must survive quitting the game, so the file layout changes. The pattern to follow every time you add saved data:

```kotlin
private const val VERSION = 2          // was 1

// writeTo: new fields
out.writeBoolean(lockOnMine)           // after density
out.writeInt(lockedSections)           // after completedSections
out.writeByte((if (s.complete) 1 else 0) or (if (s.locked) 2 else 0))  // was writeBoolean(complete)

// readFrom: accept BOTH versions
val version = inp.readInt()
if (version != 1 && version != VERSION) throw IOException("Unsupported version")
val lockOnMine = if (version >= 2) inp.readBoolean() else false
// ...and per section:
if (version >= 2) { val bits = inp.readUnsignedByte(); s.complete = bits and 1 != 0; s.locked = bits and 2 != 0 }
else s.complete = inp.readBoolean()
```

A unit test builds a version-1 file by hand and checks that it still loads, so you can trust old saves keep working.

### 5.4 Step 3: the reaction, in `PulseSweeperView.kt`

The view decides between "run over" and "section locked" by looking at `res.locked`:

```kotlin
// inside infApply(), before the normal reveal handling
val lockedNow = res.locked
if (res.exploded && lockedNow != null) { infLockSection(lockedNow, res.explodedX, res.explodedY); return }
if (res.exploded) { infExplode(res.explodedX, res.explodedY); return }
```

`infLockSection` is pure effects: shake, flash, a smaller explosion, the text, the sound, the flags dropping in one by one, a listener callback and an autosave. The key lines:

```kotlin
shake.add(0.7f); flash = max(flash, 0.55f); sfx.play(SoundFx.BOOM, volume = 0.7f)
addText(Strings.t(Str.SECTION_LOCKED), cx, cy - tile * 0.8f, Theme.ROSE, 1.6f, 1.4f)
infRenderer.markLocked(sec.sx, sec.sy, now)          // starts the lock animation
listener?.onSectionLocked(inf.lockedSections)        // lets the host app react
saveInfinite(false)
```

Tapping a hidden tile inside a locked section gives the same "denied" feedback as tapping a flag.

### 5.5 Step 4: new text and the switch

```kotlin
// i18n/Strings.kt, in the Str enum: always give BOTH languages
SECTION_LOCKED("SECTION LOCKED", "بخش قفل شد!"),

// PulseSweeper.kt, in PulseSweeperConfig (also add it to toBundle / fromBundle)
val lockSectionOnMine: Boolean = false,

// PulseSweeper.kt, in PulseSweeperListener
fun onSectionLocked(totalLocked: Int) {}
```

Turn it on from the host app:

```kotlin
PulseSweeper.launch(context, PulseSweeperConfig(lockSectionOnMine = true))
```

The rule is applied to **new** maps. A saved map keeps the rule it started with, because it is stored inside the save.

### 5.6 Step 5: tests (`LockModeTest.kt`)

Seven tests cover: the default rule still ends the run; a mine locks only its own section; a locked section is frozen (reveal, flag and chord all refused); flood fill never enters it; `sectionStatus` for every case; the locked state survives save and load; version-1 files still load.

## 6. Example 2: a square on locked sections that shows their neighbours

### 6.1 What you get

Every locked section is drawn with:

- a dim, rose-tinted fill, so it reads as frozen;
- a **square frame** with a soft glow, and a flash plus an expanding square when it first locks;
- a **3x3 neighbourhood map** in its centre. The middle cell is the lock. The eight cells around it are the eight surrounding sections:

| Colour | Meaning |
| --- | --- |
| Teal | section complete |
| Rose | section locked |
| Amber | being played (something revealed or flagged) |
| Dim violet | untouched |

When the section is too small on screen for a map (under about 36 dp), only the lock icon is drawn. When you zoom far out and the map becomes a pixel overview, locked sections get a rose tint and still show their frame.

### 6.2 Where the drawing happens

Everything is in `ui/InfiniteBoardRenderer.kt`. Each frame draws tiles first, then `drawSections()` on top. That function draws the grid lines and then one decoration per special section:

```kotlin
val st = f.field.section(sx, sy) ?: continue
if (st.locked) drawLocked(canvas, f, sx, sy, overview)
else if (st.complete) drawComplete(canvas, f, sx, sy, overview)
```

So to decorate another kind of section, add a branch here and write a `drawXxx` function. Particles and floating texts are drawn later by the view, so they always appear above your overlay.

### 6.3 The frame

A section is `sec = tile * 8` pixels wide. Its top-left corner on screen comes from the camera:

```kotlin
val sec  = f.tile * 8f
val left = sx(f, (sx * 8).toDouble())     // screen x of the section's left edge
val top  = sy(f, (sy * 8).toDouble())
rect.set(left, top, left + sec, top + sec)
rect.inset(bw / 2f, bw / 2f)               // stroke is centred on the edge
paint.style = Paint.Style.STROKE
paint.color = Theme.ROSE
paint.strokeWidth = bw * 3.2f; paint.alpha = 50;  canvas.drawRoundRect(rect, radius, radius, paint)   // glow
paint.strokeWidth = bw;        paint.alpha = 240; canvas.drawRoundRect(rect, radius, radius, paint)   // crisp line
```

Pick the line width from the zoom so it never disappears or gets huge: `(t * 0.1f).coerceIn(density * 1.5f, density * 4f)`.

### 6.4 The neighbourhood map

```kotlin
private fun drawNeighbourhood(canvas: Canvas, f: InfiniteFrame, sx: Int, sy: Int,
                              cx: Float, cy: Float, sec: Float) {
    if (sec < density * 36f) { drawLock(canvas, cx, cy, min(sec * 0.55f, density * 26f)); return }
    val cell = min(sec / 6f, density * 18f)
    val gap = cell * 0.18f
    val total = cell * 3f + gap * 2f
    val ox = cx - total / 2f ; val oy = cy - total / 2f
    // dark backing panel so the colours read on any tile
    for (dy in -1..1) for (dx in -1..1) {
        val x0 = ox + (dx + 1) * (cell + gap)
        val y0 = oy + (dy + 1) * (cell + gap)
        rect.set(x0, y0, x0 + cell, y0 + cell)
        if (dx == 0 && dy == 0) { /* the lock cell */ }
        else {
            paint.color = statusColor(f.field.sectionStatus(sx + dx, sy + dy))
            canvas.drawRoundRect(rect, cell * 0.2f, cell * 0.2f, paint)
        }
    }
}
```

The whole trick is `f.field.sectionStatus(sx + dx, sy + dy)`: neighbouring sections are just the section coordinates plus or minus one.

### 6.5 Variations

- **Only the square, no map:** delete the `drawNeighbourhood(...)` call at the end of `drawLocked`, and call `drawLock` there instead.
- **A bigger neighbourhood (5x5):** introduce `val r = 2`, loop `for (dy in -r..r)`, use `total = cell * (2 * r + 1) + gap * 2 * r`, and index cells with `(dx + r)`. Use `sec / 8f` for the cell size.
- **Different colours or more states:** change `statusColor()` and add a value to `SectionStatus`, then fill it in `sectionStatus()`. The compiler will point at every `when` you need to extend.
- **Show the status on every section, not only locked ones:** call `drawNeighbourhood` from `drawSections` for sections whose status is `IN_PROGRESS` when the map is zoomed out (`overview == true`).
- **A square drawn outside the section instead of inside:** inflate the rectangle before drawing, as the lock flash does with `grow`.

## 7. Applying the ready-made patch

From the library root (the folder containing `src/`):

```
patch -p1 --dry-run < lock-section-mode.patch    # check first
patch -p1 < lock-section-mode.patch
```

(`git apply lock-section-mode.patch` works too.) It touches six files: the field, the config and listener, the strings, the renderer, the view and the new test file. It applies cleanly to the delivered code. If you have changed those files since, apply by hand using sections 5 and 6; each step names the exact function.

## 8. Checklist when you add new state to a section

Whenever you invent another per-section state (for example "bonus section" or "cursed section"), walk through these in order:

1. Add the field to `InfiniteField.Section` (use a bit in a `Long` mask if it is per tile).
2. Enforce it in `reveal`, `chord`, `toggleFlag`, `canOpen` and `finishAction`.
3. Add it to `SectionStatus` and `sectionStatus()` if it should be visible.
4. Save it: bump `VERSION`, write it, read it, and keep reading the old version.
5. Draw it: a branch in `drawSections()`, plus a tint in `drawOverview()` for the zoomed-out view.
6. React to it in the view (`infApply`) and add any text to `Str` in both languages.
7. Expose a config option or listener callback in `PulseSweeper.kt` if the host app needs it.
8. Add tests: rule, persistence, and old-save compatibility.

## 9. Things worth knowing

- **Section size is not a one-line change.** `SECTION_SIZE` exists as a constant, but the value 8 is baked into the code as `shr 3`, `and 7`, `* 8` and 64-bit masks in about 60 places across `InfiniteField`, the renderer and the view. 8x8 = 64 tiles is the design: one section is one `Long`. A smaller section (for example 4x4 = 16 bits) is possible but needs all of those places changed; a larger one needs a `LongArray` per section. I should have said this clearly when I delivered the first version.
- **With lock mode on there is no game over.** The run only ends when the player leaves. If you want a limit, see the ideas below.
- **Locked sections stay locked,** even after reload. There is deliberately no unlock path yet.
- **Do not change the mine formula after release.** Mines come from the seed, so changing `hash()` or the density would rearrange every saved map.
- **Persian text** in the canvas is shaped by Android itself. If a device lacks a good Persian font, pass a custom `Typeface` in the `text()` helper.

## 10. Ideas that build on these two

- **Limit the locks.** In `lockSection`, end the run on the third lock by calling the existing explosion path instead of returning a locked result. This is an untested sketch that follows the same pattern:

```kotlin
if (lockedSections >= MAX_LOCKS) { explode(x, y); return ActionResult(exploded = true, explodedX = x, explodedY = y) }
```

- **Score penalty.** In `infLockSection`, subtract points from the `ScoreKeeper`, or reset the combo.
- **Unlock a section.** Add `fun unlock(sx, sy)` to the field (clear `locked`, `lockedSections--`), show an "Unlock" button in the view, and charge points for it.
- **Locks in the HUD.** Add a second chip next to the sections counter using `inf.lockedSections`.
- **Host-app rewards.** Use `onSectionCleared` and `onSectionLocked` to drive coins, analytics or achievements without touching the library.
