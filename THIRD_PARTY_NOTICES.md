# Third-party material

## Example photos in the blend mode chooser

`res/drawable-nodpi/mode_*.jpg` are made from two photos from Wikimedia Commons, both dedicated to the public domain
under **CC0 1.0** (no attribution required; credited here anyway):

- *Night skyline of Toronto, Canada 374759.jpg*, Andrew Gosine (via Pexels / Wikimedia Commons), CC0 1.0.
  https://commons.wikimedia.org/wiki/File:Night_skyline_of_Toronto,_Canada_374759.jpg
- *Sunset silhouette of man (Unsplash).jpg*, Evan Kirby (via Unsplash / Wikimedia Commons), CC0 1.0.
  https://commons.wikimedia.org/wiki/File:Sunset_silhouette_of_man_(Unsplash).jpg

For Darken (`mode_darken_layer1.jpg`, `mode_darken_layer2.jpg`, `mode_darken.jpg`), two more, also **CC0 1.0**:

- *Horizon person silhouette (Unsplash).jpg*, Chris Roe (via Unsplash / Wikimedia Commons), CC0 1.0.
  https://commons.wikimedia.org/wiki/File:Horizon_person_silhouette_(Unsplash).jpg
- *Diverse autumn leaves (Unsplash).jpg*, kazuend (via Unsplash / Wikimedia Commons), CC0 1.0.
  https://commons.wikimedia.org/wiki/File:Diverse_autumn_leaves_(Unsplash).jpg

All were cropped to 3:2 and scaled to 1200x800 before blending. `mode_layer1.jpg` and `mode_layer2.jpg` are the first
two photos scaled down; `mode_film.jpg`, `mode_average.jpg`,
`mode_lighten.jpg` and `mode_darken.jpg` are the pairs blended at 1200x800 with MultiExpo's own blend code (`Blend`,
the Darken one through the desktop harness `tools/blend.sh`), then scaled down.

## App icon

`res/drawable-*/ic_launcher.png` (and the 512 px master `tools/icon-512.png`): a head-and-shoulders profile drawn for
MultiExpo, filled with a crop of *Pink cherry blossom on blue (Unsplash).jpg*, Karolien Brughmans (via Unsplash /
Wikimedia Commons), **CC0 1.0**. https://commons.wikimedia.org/wiki/File:Pink_cherry_blossom_on_blue_(Unsplash).jpg

## Code

- `BaseActivity`, `Logger`, `CameraController` and others come from AnalogSim (same author). Its BaseActivity follows
  ma1co's PMCADemo as used in TimeLapse by Jonas Juffinger (MIT).
- `AutoPowerOff` uses the camera framework's "apo" broadcast as TimeLapse (MIT) and Recipe Lab do; no code copied.
- Sony API stubs (`libs/sony-stubs.jar`, compile only, not shipped) are assembled from ma1co's OpenMemories-Framework.
