# Suiren Visual & Diagram Prompt Manifest

This manifest lists ready-to-run prompts for generating companion PNG illustrations and SVG diagrams. Save generated PNGs into `figures/` and reference them from the manuscript Markdown (`![Caption](../figures/name.png)`).

## Automated Build Integration
Both `build/build.ps1` and `build/build.sh` pass `--resource-path` pointing at the package root, `manuscript/`, and `figures/`, so Pandoc embeds every `figures/*.svg` and `figures/*.png` automatically during DOCX and PDF builds.

## Companion PNG Illustration Prompts (Optional Upgrades)
1. **Front Cover (`figures/suiren-cover.png`)**
   * *Prompt:* Clean editorial technical book cover illustration on dark charcoal slate background (`#1e293b`). Two skilled hands working a wooden fire-drill, sparks rising and morphing into a warm ember-orange distributed network node-and-edge lattice. Balanced, minimalist, no clutter, no tattoos, no extra text.
2. **Part I Opener Metaphor (`figures/part1-wire-contract.png`)**
   * *Prompt:* Minimalist flat technical editorial illustration showing a clean wooden bridge separating two islands representing local Java objects and a remote gRPC network. Warm slate (`#1e293b`) and ember (`#9a3412`) palette on crisp off-white background (`#f8fafc`). No text.
3. **Part II Opener Metaphor (`figures/part2-deterministic-state.png`)**
   * *Prompt:* Minimalist flat technical editorial illustration of a brass compass and mechanical gear locked inside a crystal cube, symbolizing deterministic, thread-safe, durable state. Warm slate and ember palette on off-white background. No text.
4. **Part III Opener Metaphor (`figures/part3-streaming-flow.png`)**
   * *Prompt:* Minimalist flat technical editorial illustration of glowing water/ember beads flowing smoothly through a controlled valve into three balanced channels, symbolizing gRPC streaming, backpressure, and shard routing. Warm slate and ember palette on off-white background. No text.
5. **Part IV Opener Metaphor (`figures/part4-quality-gates.png`)**
   * *Prompt:* Minimalist flat technical editorial illustration of three clean architectural arches in alignment with a guiding ember beam passing straight through, symbolizing JUnit 5, PMD, and JaCoCo quality gates. Warm slate and ember palette on off-white background. No text.

## Embedded SVG Diagrams (Included in `figures/`)
Every chapter (`01` through `12`) already includes a publication-ready SVG diagram generated in `figures/chXX-*.svg` and embedded directly under its `### Architecture Seam Sketch` section.
