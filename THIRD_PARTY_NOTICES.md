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

`res/drawable-*/ic_launcher.png` (512 px master: `tools/icon-512.png`) is drawn for MultiExpo: two overlapping
profiles in flat colours, no third-party material.

## Code

- `BaseActivity`, `Logger`, `CameraController` and others come from AnalogSim (same author). Its BaseActivity follows
  ma1co's PMCADemo `BaseActivity` as included in TimeLapse by Jonas Juffinger (MIT, licence text below).
- `AutoPowerOff` uses the camera framework's "apo" broadcast as TimeLapse (MIT) and Recipe Lab do; no code copied.
- Recipe Lab by André Domingues (https://github.com/voxivoid/recipe-lab-sony-pmca, GPL-3.0): facts about the camera
  were learned from its documentation and issues (key codes, the auto power-off hold, settings behaviour, the
  script-based build approach). No Recipe Lab code or data is in MultiExpo.
- Sony API stubs (`libs/sony-stubs.jar`, compile only, not in this repository or the APK) are assembled from ma1co's
  [OpenMemories-Framework](https://github.com/ma1co/OpenMemories-Framework). The app is installed with
  [Sony-PMCA-RE](https://github.com/ma1co/Sony-PMCA-RE).

### TimeLapse — MIT

```
The MIT License (MIT)

Copyright (c) 2017 Jonas Juffinger

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```
