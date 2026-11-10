# MultiExpo changelog

## 0.9.2 – series pace, finish screen keys, less memory
- 0.9.1 camera log: the two-thread save works. 2 layers in 62 s (0.7.8: 114-130 s), the encoder waited 1.6 s for
  strips, so the encoder (55 s, of which colour conversion 17 s) is now what a 2-layer save waits for. 3 layers in
  93 s: there the encoder waited 34 s, decode + blend (81 s) are the limit. A save that ran while shooting took 88 s.
  The save interrupted in 0.9.0 started again and finished; continuing one was not exercised.
- User: the series is slow and seems to wait for the shots to be processed. It did (0.9.1): shutter to file was
  2.6 s at 1/30 s, so 3.1 s a frame. The next shot now follows 0.4 s after the exposure ends (shutter callback +
  exposure time), without waiting for the file; the files are matched to the shots in order as before.
- User: on the finish screen down changed the mode and right changed the buttons, which makes no sense with the
  buttons stacked. Now up/down (and the wheel) move between the buttons, left/right change the blend mode; the
  mode card's arrows point left and right.
- Log: "out of memory copying the ghost" when the finish screen opened during a save (no picture shown). The
  ghost, the finish picture and the saved-stack pictures are now 16-bit bitmaps (half the memory); they are
  dithered to 4 bits a channel for the screen anyway.

## 0.9.1 – what the first 0.9.0 camera log showed
- User, on 0.9.0: the app seems slower overall. The log (three sessions, one save, a 3-shot series) does not show
  it in anything that is timed: ghost preparation 769 ms (0.7.8: 705), preview decode 500 (586), ghost blend 455
  (527), grid thumbnail 167 (150), viewer 110 (103), medians. The save ran at the old speed: 50 % after 59 s
  (decode 12.0, blend 11.7, to sRGB 3.0, encode 28.2), so the encoder changes of 0.8.0 gained nothing measurable.
  Drawing the screens is not timed. The log did show three real faults and one opening:
- **Continuing a save failed**: `ftruncate failed: EINVAL` on the camera's card, counted as a failed save. The
  unfinished file is no longer cut back: the save seeks to its checkpoint and writes on from there
  (`RandomAccessFile`), the checkpoint records the write position instead of the file length.
- **"Out of memory building the ghost"** when the finish screen changed the blend mode. `sdk=16` in the log: bitmaps
  live in the 24 MB heap. The ghost is now blended and published in 32-row bands (no full-size pixel arrays, about
  3.4 MB less at the peak), and the Undo composite is given up when there is no room for it (Undo then rebuilds
  from the previews).
- **A series fired the next shot into a running exposure**: the camera reports the shutter when it opens, not when
  a 3.2 s exposure ends. The series now goes on when the last picture's file has arrived.
- **The camera has 4 CPU cores** (logged since 0.8.0). A save now decodes and blends on a second thread, one strip
  ahead of the encoder (`Stacker.StripSource`, +1.5 MB). Decode + blend + sRGB (53 s) and encode (56 s) ran one
  after the other; side by side a 2-layer save should take about 60 s instead of 118. Not measured yet: the log
  line of a save now ends with "waited n" (how long the encoder waited for strips).
- The shooting overlay redraws only when something on it changed.

## 0.9.0 – new design (not yet camera-tested, never seen on a screen)
- The redesign concept (`design/redesign-concept.html`) built into all screens. Drawn blind: there is no way to
  render the camera's views on the PC, so positions were worked out by arithmetic for both displays (853 and 640
  wide). Expect things to nudge after the first look.
- `Theme`: near-black ground, cards one step lighter, light text, one mint accent, orange for warnings, a soft red
  for Discard/Delete. Every colour is on the frame buffer's 16 levels (multiples of 17) and solid: no translucency,
  shadows or gradients. The film look (amber, cream, monospace, sprocket holes) is gone. The concept's fonts (Inter,
  Space Grotesk) are **not** shipped: the system sans is used.
- **Shooting**: pills top left (layers, blend mode, series countdown, burnt-out warning), the save as a card with a
  progress bar top right, one rounded bar at the bottom with labelled shutter, aperture, ISO and ghost. Pills that
  do not fit beside the save card are left out, the later ones first.
- **Blend mode**: the four modes as a segmented control, Layer 1 + Layer 2 = Result in one row (the result picture
  is now as small as the layers: 176x118 device pixels, it was 404x250), two text cards.
- **Finish**: the picture on the left, a panel on the right with the blend mode card (up/down), the warning, and
  Save / Keep shooting / Discard as buttons, the chosen one filled. The picture is smaller than before.
- **Settings**: a card per setting on the left; on the right the explanation and a compact button list.
- **Saved stacks / first-layer picker**: same grid, new colours, rounded placeholders, a thin accent ring.
- **Full-screen view**: title card and counter on top, one bar with the buttons at the bottom.

## 0.8.0 – faster and leaner (not yet camera-tested)
- From a code review; nothing here has run on the camera yet. PC tests pass and the APK builds.
- **"Per layer" full-res mode removed** (Settings: Full-res). It only paid off from about 8 layers and cost 144 MB
  working files and a minute of card I/O per shot. Saves are always rendered from the shots. Working files left on
  the card (`MULTIEXP/WORK/*.RAW`) are deleted at the next start; an old `stack.json` still loads.
- **Ghost opacity (up/down) no longer re-dithers the ghost**: the colours are straight, so only the alpha bytes are
  rewritten (`GhostDither.setAlpha`). Expect "ghost alpha n/15 in … ms" in the log instead of a 0.7 s preparation.
- **Encoder**: colour conversion by tables, the padding out of the pixel loop, a table for the Huffman bit counts.
  The `.THM` preview now comes from the block means the DCT computes anyway (`JpegWriter.thumb()`), so `ThumbMaker`
  and its pass over all 24 MP are gone. The JPEG itself is unchanged (same PSNR in the tests).
- **Save timings split** in the log: "to sRGB" (`Blend.toArgb`), "encode", and "of which colour" (the YCbCr
  conversion). Check these on the next camera save before optimising further.
- **Average** blends in 32-bit arithmetic (was three 64-bit multiplications per pixel).
- **Card full no longer loses a stack**: a save is not started with less than 40 MB free, and running out of room
  mid-save is not counted as a failure (like a card that is not mounted).
- **Undo any number of layers** (was one step). The ghost keeps one composite back; further back it rebuilds from
  the previews (the id-prefix rule already did that), about a second per remaining layer.
- **Delete a saved stack**: Trash in the grid or the full-screen view asks, Trash again on the same stack deletes its
  `.JPG`, `.THM` and `.JSN`. The single shots stay. Legend bands grow to two lines where the legend wraps.
- **Blend mode on the finish screen**: Up/Down blend the same shots in another mode (all layers alike; a stack shot
  in mixed modes also has "as shot"), and the picture updates when the ghost thread has blended the previews again.
  The stack keeps the mode chosen last. Film exposure was set when the shots were taken, so shots taken for
  Lighten may come out bright in Film. `Stack.setModes` gives changed layers new ids; the first keeps its id.
- **First layer from the card**: Settings, "First layer" opens the grid on the camera's photos (`DCIM/*/*.JPG`,
  newest first by folder and name, thumbnails from the embedded preview); OK makes one the stack's first layer.
  Only with an empty stack. "No layers yet" now points to it.
- **Open a saved stack as the stack again**: C2 in the full-screen view reads the stack record (`.JSN`) and adds its
  shots and modes as the current stack, if the stack is empty and all shots are still on the card. Finish it in
  another blend mode or add layers; saving makes a new `MEXnnnnn`, the old one stays.
- **Burnt-out warning**: for a Film stack the info line (and the finish screen) shows "burnt out n%" when 3 % or
  more of the ghost is pure white. With the film shoulder one white layer stays below white, so this only counts
  where the layers added up far past it.
- **Series**: Settings, "Series" = 3, 5 or 10 shots. One shutter press takes that many layers, each as soon as the
  camera is done with the one before (no focusing in between). The shutter, MENU or any button that shows something
  stops it; the info line counts down. Not above 10: a save opens one decoder per layer (about 5 MB of native memory
  each) and more than 5 layers were never saved on the camera.
- **Long exposures are no longer cut off**: the shot timeout was a fixed 4 s, so an exposure longer than that was
  cancelled; it is now 4 s plus twice the exposure (as in pmca-core, untested there too).
- **Saves go on where they stopped.** The JPEG now has a restart marker after every row of MCUs, so the file can be
  continued at any such row (`JpegWriter.checkpoint` / `resume`; the tests check that a continued file is byte for
  byte the same). The save records how far it is every 10 % and when the app is left (`Stack.checkpoint`: file,
  rows, length, quality); the next start cuts the `.TMP` back to that length and goes on. Anything that does not
  fit (file shorter, other quality, a counted failure) starts the file again as before. A continued save makes
  its `.THM` by decoding the finished JPEG at 1/8 (a few seconds). MENU while saving now says the save pauses.
- **A failed save is retried when the app is opened again**, as its message says. Before, the next shot retried at
  once, so one passing problem could use up both tries within seconds.

## 0.7.8 – cleaner settings
- User, on 0.7.7: the descriptions are cut off; the button list should be even and centred.
- The chosen setting's description now has its own place under the list, wrapped onto up to two lines (it was one
  line inside the row, cut off at the edge), with shorter, plainer texts. Rows a little tighter.
- "Buttons while shooting" as a grid: every column as wide as the widest item, equal gaps, the block centred
  (`Theme.legendGrid`; four columns, two only if four cannot fit even with small gaps). A thin rule above it.

## 0.7.7 – buttons listed in the settings, clean view fixed (try 2)
- 0.7.6 camera test: C2 arrives (623) and the log shows the clean view switching on and off with every press, but
  the screen did not change; a second press made it flicker. Hiding the info line (GONE) left the camera showing the
  old frame: it seems to show a new frame only when something is drawn (like AnalogSim's stale EVF frame). Now the
  info line stays and draws a single nearly transparent pixel in clean view. Camera-tested: works.
- User: no button legend over live view; list the buttons in the settings, and show only the settings key, in the
  info line. The legend band is gone; the info line ends with "Fn Settings" on the right, the status left of it in a
  shorter form when the line is too narrow (finder). The settings list "Buttons while shooting" below the settings.
  The "Button help" setting is gone.

## 0.7.6 – C1/C2 in the legend, clean view
- User, on 0.7.5: works; show the button in the legend; C2 should hide the UI and show only live view.
- Shooting legend: "C1 Stacks" and "C2 Clean view" (it wraps onto a second line where needed); the grid and the
  full-screen view list "C1 Close".
- C2 (scan code 623, `ISV_KEY_CUSTOM2`, from Recipe Lab's table) toggles the clean view: no info line, legend, save
  band or ghost, only live view. Shutter, half press and the dials keep it clean (shooting works as usual); C2 again,
  MENU (which then does not exit) or any other button that shows something brings the screen back. The "Ready"
  message after a save is skipped while clean; errors still show. Every start begins with the normal view.

## 0.7.5 – grid fills the width, C1 opens it, placeholders for saves
- User, on 0.7.4: works; use the space left and right; C1 should open the viewer; show the stacks being saved and
  waiting too.
- Five columns on the 16:9 rear panel, four in the finder; spare width goes into the gaps, so the previews reach the
  edges (they were 4 columns everywhere, with wide black margins on the panel). Slightly larger previews too.
- C1 (scan code 622, `ISV_KEY_CUSTOM1`; from Recipe Lab's table, not yet seen on the a6500) opens the grid from the
  shooting screen and closes it again.
- The stack being saved and the ones waiting come first as placeholders: "SAVING 35%" with a progress bar that
  follows the save, "IN QUEUE", mode, date and layers. When a save finishes, the grid reloads and the placeholder
  becomes the picture. OK on a placeholder says it is still being saved; the full-screen view skips them.

## 0.7.4 – saved stacks as a grid, ordered by time
- User: the saved stacks are not always in order; some get a "wrong number". Cause: a save took the lowest free
  MEXnnnnn number, so after a stack was deleted on the PC the next save reused its number, and the viewer (sorted by
  number) showed it among the old ones. Now a save takes the highest number in use + 1.
- Fn, Saved stacks opens a grid (`GridScreen`): 4 x 3 previews from the .THM files, dithered for the 16-bit frame
  buffer like the ghost, with date and layer count under each; the selected one's details on top. Wheel/left/right
  step, up/down a row, OK opens it full-screen (left/right browse in the same order, OK/MENU back to the grid), MENU
  or a half press back to shooting.
- Order: newest first by the time the first shot was taken (stack record, or the save's EXIF), not by number and not
  by file time (the camera's clock is never set). 0.4.x saves without a date come last. `StackGrid` (pure Java,
  tested): order, numbering, dates, grid moves.

## 0.7.3 – simpler icon
- User: simpler, in the flat style of AnalogSim's icon, and recognisably "multiple exposure". Two profiles offset in
  teal and amber, their overlap light cream (light adding up), on a dark rounded square; readable at 48 px. No photo
  any more (the 0.7.2 blossom credit is gone from THIRD_PARTY_NOTICES.md).

## 0.7.2 – new app icon
- A double-exposure icon in the style the user showed: a head-and-shoulders profile (drawn for the app) filled with
  pink cherry blossoms against blue sky (CC0 photo, THIRD_PARTY_NOTICES.md) on a white print. Replaces the film-frame
  icon copied from AnalogSim, so the two apps are told apart in the camera's list. 512 px master in tools/icon-512.png.

## 0.7.1 – Darken has its own example pair
- User, on the harness: with the night city, Darken removes the sunset sky completely. Correct (the city is darker
  everywhere in the sky), but a poor example for Darken, which replaces bright areas.
- The chooser shows Darken with two more CC0 photos (a field under a bright sky, autumn leaves; THIRD_PARTY_NOTICES.md):
  the leaves fill the sky, the dark ground and the small figure stay. Result made with tools/blend.sh (the app's code).

## Lighten/Darken rework (LIGHTEN-DARKEN.md), step 1: desktop test harness
- `tools/blend.sh MODE OUT a.jpg b.jpg [...]` runs the app's own blend, output and JPEG code (the sources listed in
  `tools/pure-sources.txt`, also used by `tools/test.sh`) on the PC, as the app's save does: 32-row strips, each layer
  in turn through `Blend.apply`, `JpegWriter` at quality 92 with the first shot's EXIF. Writes result.jpg (and
  result.png with --png) and, for Lighten/Darken, mask_L2.png ... (the new shot's weight per pixel).
- `--method old` is the app's current Lighten/Darken (0.6.3, soft per pixel); `--method new` (the soft luminance mask)
  follows in step 2. `MaskConfig` holds the spec's parameters and defaults; the harness sets them as name=value.
- `Blend.apply` got an optional weights output for the debug mask (null in the app).
- Check: harness output on the CC0 example pair equals an independent Python implementation (Lighten 0 of 1.09 M
  pixels differ, Darken 1; masks identical). The app itself is unchanged.

## 0.7.0 – automatic exposure in Film
- Fn: "Film layers" 2 / 3 / 4 / Off (default 2; the user shoots 2-4 layers, mostly 2). With Film chosen, the camera's
  exposure compensation is the user's own value minus log2(layers) (-1, -1.7, -2 EV), for every Film layer including
  the first, so the layers add up to one normal exposure. Other modes: the user's own value.
- Through CameraController.applyLook: the user's value is on disk before the first change and restored in release()
  (every pause) and, after a crash, at the next open. In M with a fixed ISO the camera ignores compensation: the info
  line then says "-1 EV by hand" instead of "auto".
- Not tried on the camera yet: whether exposure-compensation (verified via EXIF in AnalogSim) changes the metered
  exposure in A/S/P on the a6500 while the app holds the camera.

## 0.6.5 – saves only while the app is in front; viewer and preview fixes
- 0.6.x camera test: keep-awake works (saves MEX00012-15 finished with the camera left alone: 5 layers 264 s, 2 layers
  131-138 s; auto power-off given back after). The viewer is fast with previews (~0.3 s).
- A 2-layer Film save was lost: it started, the app paused at 120 s, the save went on in the background while the
  camera left for USB/power-off, failed without the card and was given up. Now Stacker pauses with the activity
  (setPaused) and resumes with it; a failure while the card is not mounted never counts towards giving a save up.
- Viewer: the 1616x1080 saves of 0.4.x were decoded whole (7 MB) and ran out of memory next to a running save; now at
  most ~1000 px wide.
- ThumbMaker divided per pixel: the encode part of a save grew from 56 s (0.5.1) to 67-70 s; now block by block.

## 0.6.4 – settings as a full screen
- User: in the Fn settings the button legends overlap. The panel was drawn over live view, its legend on top of the
  shooting screen's legend and info line. Now the settings cover the whole screen, with the legend in its own band.

## 0.6.3 – soft Lighten and Darken
- User, on the chooser's examples: Lighten and Darken look rough, a hard "dome" in the sky. Where both shots are
  about as bright, the whole-pixel choice flipped between them along a hard edge.
- Now a soft choice by luminance: weight 1/(1 + 2^(-4d)) for d stops brighter (darker): 94 % at 1 stop, > 99 % at 2,
  half and half when equal. Compared on the PC at 1/4, 1/2 and 1 stop: 1 stop removes the dome, silhouettes and
  lights stay crisp. Integer only (log2 and weight tables). Still whole-pixel mixes: a test over 2000 random pairs
  checks every channel stays between the two inputs (no new colours, unlike 0.4.x per channel).
- Example pictures for Lighten and Darken regenerated with the same integer maths.

## 0.6.2 – blend mode chooser with example pictures
- Left/right open the blend mode chooser (`ModeChooser`) on the current mode; left/right or the wheel change it,
  OK/Fn/MENU close it, half press or shutter close it and shoot. It shows two example layers, the chosen mode's result
  and what the mode does, looks like and is for.
- Examples: two CC0 photos from Wikimedia Commons (Toronto skyline at night, A. Gosine; sunset silhouette, E. Kirby;
  THIRD_PARTY_NOTICES.md), blended at 1200x800 on the PC with the same maths as `Blend`, shipped as 100 KB of JPEGs
  in res/drawable-nodpi.

## 0.6.1 – milestone 6: button legends, no layer review
- User, on 0.6.0: the review after each layer takes long and then the ghost too; not needed, the ghost shows the
  stack. Removed (a plan item dropped by the user); the ghost appears as soon as it is ready.
- User: which button does what? Button legends as in AnalogSim (Theme.legend: amber key chips, drawn arrows for
  left/right and up/down) on every screen: the shooting screen in a band above the info line, the finish screen, the
  viewer, the settings. Fn panel: "Button help" on/off replaces "Review".

## 0.6.0 – milestone 6 (polish)
- Finish screen (centre): the composite with Save / Keep shooting / Discard (wheel or left/right, centre confirms,
  MENU back); Discard asks once more with Cancel preselected. Replaces "centre twice" and "centre, Trash twice";
  Trash is only Undo again.
- Review: after each layer the composite is shown for 2 s (any key ends it; shutter and half press go on to shoot);
  not while keys were pressed in the last 2 s. Fn panel: Review on/off.
- Film exposure hint in the info line: -1 EV for the 2nd layer, -1.7 for the 3rd, -2 for the 4th (-log2(n), 1/3 EV).
- Each save also writes MEXnnnnn.THM (750x500 preview, `ThumbMaker` while streaming) and MEXnnnnn.JSN (stack record:
  source files, mode per layer, first shot's date; .JSN because card names must be 8.3).
- Viewer (Fn, Saved stacks): saved composites newest first, left/right or the wheel browse; older saves without a
  preview are decoded at 1/8.
- At start with no save waiting: stale .TMP files and unused working files are deleted, an empty WORK folder too.

## 0.5.2 – milestone 5: the camera stays on while saving
- 0.5.1 camera result (first full-resolution save): MULTIEXP/AVERAGE/MEX00011.JPG, 2 layers, 6000x4000, 2.2 MB, EXIF
  of the first shot, in 127 s: decoders 4 s, decode 35 s, blend 30 s, encode 56 s. PC recomputation from the
  originals at full size: 47.9 dB, mean difference 0.6 levels. No seams: row-to-row change at strip boundaries 1.343
  vs 1.332 at JPEG block rows that are not strip boundaries. A 5-layer save: decoders 12 s (native heap 2 -> 29 MB),
  25 % after 67 s (about 4.5 min in all); the camera switched itself off before it finished.
- User: the camera switched itself off mid-save (auto power-off; the save then restarts from the beginning).
- While a save runs, auto power-off is held off with the camera framework's "apo" broadcast ("APO/NO", renewed every
  minute; TimeLapse and Recipe Lab use the same) and the screen is kept on. Given back ("APO/NORMAL") when the saves
  are done, when the app pauses, and in the crash handler. Not tried on the a6500 before.

## 0.5.1 – milestone 5: faster encoder, visible progress
- 0.5.0 camera test: no full-resolution save finished. Each started (2 region decoders opened in ~4 s, native heap
  2 -> 11 MB), reached about 1 % in 3 s, and the user left; it restarted from the beginning at every start. The small
  "SAVING x%" label was not noticed.
- JpegWriter: 4:2:0 (as the camera's JPEGs) and one colour conversion per pixel: 1.7x faster and 40 % smaller at
  24 MP on the PC. Same result as the JDK's encoder (19.9 / 51.1 dB on the test images).
- A band across the top while saving: "Saving 2 layers  35%  (1 more waiting)" with a progress bar; "Ready: MULTIEXP/
  AVERAGE/MEX00011.JPG" for 8 s when done. MENU while saving asks once more (leaving restarts the save).
- Timing in the log every 25 %; stale .TMP files of interrupted saves are deleted.

## 0.5.0 – milestone 5 (full resolution)
- Decision with the user: the plan's per-layer 144 MB working file costs about a minute per layer on this card
  (~6.5-9 MB/s, 0.4.x logs). Both ways are offered as a setting, "Full-res": "at save" (default) renders the 24 MP
  composite from the layers' JPEGs when saving, strip by strip (every mode is per pixel, so the result is the same);
  "per layer" keeps a full-resolution working composite on the card (MULTIEXP/WORK/Cn.RAW) after every shot, and a
  save only encodes it. Java first (JpegWriter); native libjpeg only if the measured save is too slow.
- Saves run in the background as a queue (stack.json "saves"): a new stack starts at once; a save interrupted by MENU
  or power-off starts again at the next start; one failing twice is given up (the shots stay on the card).
- Output: MULTIEXP/<MODE>/MEXnnnnn.JPG, 6000x4000, quality 92, EXIF of the first layer (`Exif`: APP1 copied whole,
  thumbnail link cut).
- Fn opens the settings panel (`SettingsView`): Ghost on/off, Full-res at save / per layer.
- The 1616x1080 working composite of milestone 4 is gone; the ghost is rebuilt from the previews after a restart.

## 0.4.4 – Lighten/Darken by whole pixel, saves sorted by mode
- User, on MEX00005/6: Lighten and Darken "look weird with the colours". Per-channel comparison mixed channels of
  different shots (blue mat + orange desk -> magenta in Lighten, green in Darken). Now the whole pixel with the
  higher / lower linear luminance (Rec. 709) is kept; a comparison sheet of the user's shots showed real colours only.
- Saved stacks go to MULTIEXP/FILM, AVERAGE, LIGHTEN, DARKEN or MIXED; numbers stay unique across the folders.

## 0.4.3 – milestone 4: delete the whole stack – camera-tested 2026-10-29
- Camera test: stacks of 2-10 layers in all four modes saved (MEX00003-7). Recomputed on the PC from the source
  shots' previews with the same maths: 46-48.5 dB PSNR, mean difference 0.7 levels (JPEG noise). Film shoulder: values
  over white end at a median of 244 instead of clipping. Composite ~5 s per layer, save ~8 s. Not exercised in this
  run: delete-all and a battery pull mid-stack (Undo tested in 0.4.0, resume after reopening in 0.4.1).
- Centre once offers "Centre again: save · Trash: delete all"; Trash asks once more, a second Trash deletes the stack.
  The single shots on the card are untouched; the working files are deleted by the composite thread.

## 0.4.2 – milestone 4: 8.3 name for the save's temporary file
- 0.4.1 camera test: the 9-layer stack resumed (ghost restored from the card in 3 s), layer 10 added, but every save
  failed: `MEX00001.JPG.TMP: open failed: ENOENT`. Card names must be 8.3 (LEARNINGS.md); now `MEX00001.TMP`.

## 0.4.1 – milestone 4: save without a full-size Bitmap
- 0.4.0 camera test: stacking, ghost, Undo worked; saving failed with OutOfMemoryError creating the 1616x1080 Bitmap
  for Bitmap.compress. The app's heap is 24 MB (log), and the ghost already holds ~10 MB.
- `JpegWriter`: baseline JPEG encoder (4:4:4, Annex K tables, AAN DCT) fed in strips; the save never holds more than
  one strip. Matches the JDK's encoder on smooth gradients (51.0 vs 51.1 dB).
- 0.4.0 log: composite 5-12 s per layer (card ~3 s of it, including a per-byte conversion loop); the ghost slowed to
  4-6 s while both threads ran. Byte/char conversion is now one bulk copy; the composite thread runs at background
  priority.
- Keys pressed while a save waits for the last layers to be blended now say so (they were silently ignored).

## 0.4.0 – milestone 4 (low-resolution blending)
- 0.3.3 camera test: "straight" ghost (colour not premultiplied) looked best; kept as the only style. Ghost timing:
  file 1.2-1.3 s after the shutter, preview decode 0.6-0.7 s, preparation 0.7 s.
- Stack of unlimited layers, each with its blend mode (Film, Average, Lighten, Darken; left/right), in linear light
  (`Blend`): 16-bit composite with 4 stops of headroom, film shoulder at output only if a Film layer (after the
  first) is in the stack. Lighten/Darken per channel.
- `Stacker`: ghost thread blends the 808x540 preview into an in-memory composite (the ghost); composite thread blends
  the 1616x1080 preview in 64-row strips (BitmapRegionDecoder) into 16-bit working files on the card
  (MULTIEXP/WORK/C0..C2.RAW, three rotating slots).
- `Stack`: layers with ids, saved atomically after every change (stack.json); Undo (Trash, one step), resume after
  MENU/crash/power-off, all through one id-prefix rule.
- Centre twice: saves the composite as MULTIEXP/MEXnnnnn.JPG (Bitmap.compress, 1616x1080) and starts a new stack.
- MENU waits up to 4 s for files of shots just taken.

## 0.3.3 – milestone 3: ghost preparation off the main thread, rendering styles to compare
- 0.3.2 log: shutter -> file 1.2-1.3 s (camera), preview decode 0.5-0.7 s, preparation 0.7-1.1 s on the main
  thread. User: still ~2 s and the ghost does not look great (left/right comparison not tried).
- Preparation on its own worker; dither via lookup tables, no divisions in the pixel loop. The plain ghost shows as
  soon as the preview is decoded; the prepared one replaces it.
- Left/right cycle four styles: ordered and diffused (premultiplied), straight (colour not multiplied by alpha: all
  16 levels at any opacity, right only if the display hardware applies alpha itself), plain (0.3.1 look).

## 0.3.2 – milestone 3: faster, cleaner ghost
- 0.3.1 camera test: ghost lines up exactly on the panel (750x500 -> [67,0]-[787,480] in 853x480), but it took
  4-4.5 s to decode (1/8 of the 24 MP JPEG) plus ~1.2 s for the camera to write the file, and looked posterized.
- Speed: the ghost comes from the 1616x1080 preview the a6500 embeds in every JPEG (MPF "Large Thumbnail", ~430 KB,
  same framing; `MpfPreview`), decoded at 1/2 = 808x540.
- Quality: the frame buffer must stay 16-bit with live view (0.3.0), so the ghost is prepared for it
  (`GhostDither`): scaled to its exact device pixels, opacity premultiplied, 4x4 ordered dither to the 16 levels,
  written raw and drawn 1:1. Left/right switch to plain rounding for comparison (test only).

## 0.3.1 – milestone 3 (ghost overlay)
- 0.3.0 switched the frame buffer to 32-bit (`Gpelibrary.changeFrameBufferPixel(ABGR8888)`) on the shooting screen
  and back to RGBA4444 in onPause. Camera test 2026-10-29: live view never appeared on screen (log said started),
  and the camera rebooted after the app exited (log time jumped back to ~94 s). Same symptoms as AnalogSim 0.2.4.
  The switch was safe on AnalogSim's screens without live view; with live view it is not. Removed; the ghost
  draws at 16 bits.

## 0.3.0 – milestone 3 (ghost overlay)
- Ghost: 1/8 decode of the last shot, fitted and centred over live view; up/down opacity 25/50/75 %, Fn on/off.

## 0.2.0 – milestone 2 (shoot and find the file) – camera-tested 2026-10-29
- 6 shots (3 normal, 3 at 0.5–0.7 s) linked to DSC07284–07289 in order; MENU exits cleanly.

## 0.1.0 – milestone 1 (clean project) – camera-tested 2026-10-29
- Own package `com.multiexpo`; live view, info line, dials, MENU exit. Installs next to AnalogSim.
