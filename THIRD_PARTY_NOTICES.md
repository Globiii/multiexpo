# Third-party material

## Example photos in the blend mode chooser

`res/drawable-nodpi/mode_*.jpg` are made from two photos from Wikimedia Commons, both dedicated to the public domain
under **CC0 1.0** (no attribution required; credited here anyway):

- *Night skyline of Toronto, Canada 374759.jpg*, Andrew Gosine (via Pexels / Wikimedia Commons), CC0 1.0.
  https://commons.wikimedia.org/wiki/File:Night_skyline_of_Toronto,_Canada_374759.jpg
- *Sunset silhouette of man (Unsplash).jpg*, Evan Kirby (via Unsplash / Wikimedia Commons), CC0 1.0.
  https://commons.wikimedia.org/wiki/File:Sunset_silhouette_of_man_(Unsplash).jpg

`mode_layer1.jpg` and `mode_layer2.jpg` are the two photos scaled down; `mode_film.jpg`, `mode_average.jpg`,
`mode_lighten.jpg` and `mode_darken.jpg` are the two blended at 1200x800 with MultiExpo's own blend maths (`Blend`),
then scaled down.

## Code

- `BaseActivity`, `Logger`, `CameraController` and others come from AnalogSim (same author). Its BaseActivity follows
  ma1co's PMCADemo as used in TimeLapse by Jonas Juffinger (MIT).
- `AutoPowerOff` uses the camera framework's "apo" broadcast as TimeLapse (MIT) and Recipe Lab do; no code copied.
- Sony API stubs (`libs/sony-stubs.jar`, compile only, not shipped) are assembled from ma1co's OpenMemories-Framework.
