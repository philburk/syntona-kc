With **Compose Multiplatform + Skia (`RuntimeEffect` / SkSL)**, injecting JPEGs or Compose `ImageBitmap` canvases into a shader pipeline is straightforward: you wrap any `ImageBitmap` in an `ImageShader` and pass it into your SkSL shader via `RuntimeShaderBuilder.child("inputTex", imageShader)`.

For a live music performance system (similar to modular video synthesizers like LZX or Hydra), the best layer operations are those that create organic motion from simple audio-reactive uniforms (like RMS amplitude, bass kick envelopes, or spectral centroid) without requiring complex parameter tweaking on stage.

---

### 1. Spatial & Coordinate Warping (UV Manipulation)

Instead of moving shapes, you manipulate the texture lookup coordinates (`uv`) before sampling your injected image or previous feedback frame:

* **Kaleidoscopic Mirroring (Polar Folding):** Convert Cartesian `uv` to polar coordinates `(radius, angle)`, apply `mod()` and `abs()` folding to the angle based on a `segments` uniform (e.g., 4, 6, 8, or 12), and convert back. Driving the rotation angle with a slow LFO and the fold count with MIDI triggers instantly turns a simple JPEG into a mandala.
* **Domain Warping (Fluid / Liquid Distortion):** Sample a procedural noise function (Simplex or FBM) and add its output directly to your `uv` coordinates before reading your image texture. Modulating the warp strength with low-frequency bass energy makes static graphics ripple like liquid.
* **Slit-Scan / Temporal Delay:** Use a grayscale gradient or sine wave as a lookup offset into a history texture (or radial distance from center) so different parts of the image lag behind in time, creating rubbery, elastic trails.
* **Infinite Zoom (Droste / Log-Polar Mapping):** Map `uv` through a logarithmic polar transform (`vec2(log(r), theta)`). Scrolling the `x` coordinate produces a continuous, seamless tunnel zoom that never runs out of texture resolution.

---

### 2. Feedback & Temporal Operations

Feeding the previous frame's output texture back into the current frame's shader (`ping-pong` rendering) is the backbone of psychedelic visuals:

* **Advection / Flow Feedback:** On each frame, sample the previous frame's texture slightly offset along a curl-noise vector field or away from the center (zoom feedback), multiply brightness by `0.96–0.99` to prevent whiteout, and blend the new Compose/JPEG layer on top.
* **Frame Differencing (Motion Isolation):** Subtract the previous frame from the current incoming frame (`abs(current - previous)`). This extracts only moving edges or rhythmic flashes, turning a busy photo into glowing neon outlines whenever a beat hits.
* **Hue-Shifting Trails:** Rotate the hue of the feedback buffer by a few degrees every frame (using an RGB-to-HSV/OKLCH conversion or a 3x3 rotation matrix around the luminance axis). Trails naturally cycle through rainbows as they decay.

---

### 3. Color & Signal Processing (Video Synth Style)

Borrowing techniques from analog video synthesizers yields very musical, tactile results:

* **Cosine Color Palettes (Inigo Quilez method):** Map brightness/luminance (`t`) through `a + b * cos(6.28318 * (c * t + d))`. With four `vec3` uniforms, you can smoothly morph the entire color scheme of a black-and-white Compose drawing or feedback loop between harmonic moods.
* **Solarization & Sine Wavefolding:** Pass color channels through `sin(color * frequency + phase)`. High frequencies wrap bright values back to dark, creating metallic, iridescent contour bands out of smooth gradients.
* **RGB Channel Delay / Chromatic Aberration:** Sample the red, green, and blue channels of your texture at slightly different `uv` offsets or zoom scales (`uv * 1.0`, `uv * 1.01`, `uv * 1.02`), driven by high-hat transients or snare hits.
* **Keying (Luma / Chroma Keying):** Treat dark or specific color ranges as transparent (`smoothstep(threshold, threshold + softness, luma)`) so new layers punch cleanly through older feedback layers without muddy grey buildup.

---

### 4. Compositing & Edge Effects

* **Luminance-Driven Displace (Bump/Refraction):** Use the brightness of Layer A (e.g., an audio waveform drawn on a Compose `Canvas`) to refract the `uv` coordinates of Layer B (a background JPEG), making the waveform act like a glass lens warping the image behind it.
* **Sobel / Laplacian Edge Glow:** Run a quick 3x3 neighbor sample in the fragment shader to detect high-contrast edges, colorize them, and add them back (`BlendMode.Plus`) for a glowing vector-oscilloscope aesthetic.
* **Dithering / Posterization / Halftone:** Quantize colors to `N` steps (`floor(color * steps) / steps`) or apply a Bayer matrix threshold synced to tempo subdivisions for crisp, graphic-novel textures that contrast nicely with smooth feedback blurs.

---

### Practical Tip for Compose Multiplatform Architecture

To chain these cleanly without rewriting monolithic shaders every time, structure your engine as a **ping-pong node graph** of `ImageBitmap` / offscreen surfaces:

1. **Source Pass:** Render Compose vector shapes, text, or JPEGs into `sourceBitmap`.
2. **Shader Pass A (Generator/Warp):** Run an SkSL `RuntimeShader` reading `sourceBitmap` + `feedbackReadBitmap` -> draw into `feedbackWriteBitmap`.
3. **Swap Buffers:** Swap `feedbackReadBitmap` and `feedbackWriteBitmap`.
4. **Output Pass:** Draw `feedbackReadBitmap` to the screen `Canvas` with a final color-grading/post-processing shader.

Because everything stays in GPU-backed `ImageShader` / Skia surfaces, chaining 4 to 6 passes at 1080p or 4K runs comfortably at 60 FPS across macOS, Android, and Kotlin/Wasm, leaving plenty of headroom on the audio thread.