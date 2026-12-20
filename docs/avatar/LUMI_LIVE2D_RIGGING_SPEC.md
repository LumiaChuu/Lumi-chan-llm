# Lumi-chan Live2D Cubism — Rigging Design Specification

Status: DESIGN BASELINE
Target: Full-body Live2D Cubism model
Project: Lumi-chan LLM
Development environment: Android/Termux ARM64, zero-cost tooling
Original design baseline: commit 34f7843; current repository baseline for this handoff: commit 1be3272. This specification is a local, untracked project document until committed.

## 1. Character identity lock

Use the user-provided Lumi reference image as the visual source of truth. Preserve:
- Long vivid pink twin-tail hair, with two black star-shaped hair clips.
- Golden-yellow eyes.
- Pink-and-white sailor-inspired outfit, pink bow and cyan/teal jewel.
- Black choker and black fishnet fingerless gloves.
- Pink pleated skirt, legwear and pink/white platform footwear.
- Existing face shape, proportions, palette and recognizable silhouette.

Do not redesign, age-shift, sexualize, or replace the character. Do not invent missing costume details: inspect the source artwork when a detail is unclear.

## 2. Required source-art deliverable

The rigging source must be a layered, editable PSD (or a verified Cubism-supported layered import format). A flattened PNG/JPEG is not rig-ready.

Canvas recommendation: 3000 x 5000 px portrait, transparent background. Keep the complete character inside canvas with a small safety margin. Use consistent naming and retain a non-destructive master copy.

### Layer groups and minimum separations

1. 00_GUIDES — non-exporting notes, centerline, pivot guides.
2. 01_BACK_HAIR — back hair base; left/right twin-tail bases; separated tail strands; hidden hair fill behind shoulders.
3. 02_BODY_BACK — torso/back silhouette; neck; shoulders; upper arms; forearms; hands/fingers where visible; legs.
4. 03_FACE — face base; ears; nose/shading; blush left/right; face shadow/highlight.
5. 04_EYES — left/right sclera; iris; pupil; highlights; upper lash/eyelid; lower lash; eye white masks; eyelid/closed-eye artwork.
6. 05_BROWS — left/right eyebrows, separated for expression.
7. 06_MOUTH — mouth cavity; upper/lower lip; teeth; tongue; closed-mouth line; alternate mouth shapes if authored.
8. 07_FRONT_HAIR — bangs split into independently deformable clumps; left/right side locks; hair accessories; star clips.
9. 08_CLOTHING — collar; shirt front; sleeves; bow; jewel; choker; skirt panels; glove/mesh regions; socks/legwear; shoes; independent accessories.
10. 09_FX — optional blush, sweat, sparkle and tear overlays, each independently toggleable.

### Rigging-critical drawing rules

- Draw hidden overlap/occluded regions behind every part that moves. Do not leave transparent holes when the head, arm, hair, or skirt rotates.
- Split left/right parts. Keep eyes, brows, twin-tails, arms, gloves, legs and shoes independently addressable.
- Avoid merging line art and color when they need different deformation or masking.
- Preserve clean alpha edges; no white matte fringe.
- Keep original layer names and include a layer manifest.
- Do not auto-slice a flattened image and call the result production-ready. Manual cleanup is required.
- Export a flattened preview only for review; it is not a rigging source.

## 3. Model hierarchy and deformers

Create a stable hierarchy with parent-child relationships:
- Root / whole-body transform.
- Body: torso, shoulder, arm chains, hands, hips, skirt, legs and footwear.
- Head: face, ears, eyes, brows, nose, mouth, front hair, side locks and back hair.
- Hair: independent left/right twin-tail chains with secondary strand deformers.
- Accessories: star clips, bow jewel, choker and outfit details attached to their physical parent.

Use warp deformers for broad volume and rotation deformers for rigid pivots; use art meshes for face, eyes, mouth and hair edges. Avoid excessive mesh density on mobile. Ensure deformer names are stable and documented.

## 4. Parameter contract

Use standard Cubism parameter IDs where appropriate. Confirm every ID against the actual model before connecting the app.

### Head and body
- ParamAngleX: -30..30, default 0
- ParamAngleY: -30..30, default 0
- ParamAngleZ: -30..30, default 0
- ParamBodyAngleX: -10..10, default 0
- ParamBodyAngleY: -10..10, default 0
- ParamBodyAngleZ: -10..10, default 0

### Eyes and brows
- ParamEyeBallX: -1..1, default 0
- ParamEyeBallY: -1..1, default 0
- ParamEyeLOpen: 0..1, default 1
- ParamEyeROpen: 0..1, default 1
- ParamBrowLY: -1..1, default 0 (custom ID; verify)
- ParamBrowRY: -1..1, default 0 (custom ID; verify)

### Mouth and breathing
- ParamMouthOpenY: 0..1, default 0
- ParamMouthForm: -1..1, default 0
- ParamBreath: 0..1, default 0 (custom ID; verify)

### Custom hair parameters
- ParamHairFront: -1..1, default 0
- ParamHairSideL: -1..1, default 0
- ParamHairSideR: -1..1, default 0
- ParamTwinTailL: -1..1, default 0
- ParamTwinTailR: -1..1, default 0

Custom parameters are proposals, not guaranteed defaults. Publish the final parameter manifest after rigging. Parameter ranges are design targets; tune after deformation tests.

## 5. Full-body motion and physics

Required motion groups:
- Idle: subtle breathing, micro head movement, occasional eye blink.
- Head: gentle X/Y/Z movement with smooth return to neutral.
- Eye: gaze tracking with clamping; randomized natural blink; no rapid flicker.
- Hair: front/side/back hair follow-through; twin-tail left/right independent physics.
- Body: subtle breathing and torso follow-through.
- Arms/hands: neutral idle first; add gestures only when suitable art exists.
- Skirt/accessories: restrained secondary motion; avoid clipping and excessive oscillation.
- Talking: mouth open/close driven by audio amplitude or phoneme events when TTS exists. Without audio, use subtle talking animation, not fabricated lip-sync.

Physics must be stable at variable frame rates. Clamp outputs, use delta time, reset on lifecycle resume, and avoid unbounded oscillation.

## 6. Expression set

Required expression IDs (app-level semantic IDs, not Cubism parameter IDs):
NEUTRAL, HAPPY, EXCITED, SHY, LAUGHING, SAD, THINKING, CONFUSED, SURPRISED, ANGRY, SLEEPY.

Create expression files/motions only when corresponding artwork and model support exist. Define deterministic parameter presets and transition durations. Unknown emotion maps to NEUTRAL.

## 7. Cubism export acceptance

A production Cubism asset package must contain actual exported model dependencies, as applicable:
- .moc3
- .model3.json
- texture atlas PNG(s)
- physics3 JSON when physics is authored
- pose3 JSON when pose data is authored
- expression3 JSON files when expressions are authored
- motion3 JSON files when motions are authored
- documented parameter and part ID manifest
- source layered PSD and preview

Do not invent files or create placeholders with Cubism extensions. Verify the model using a compatible Cubism runtime and official SDK/sample workflow. Record SDK version and license obligations. Check current Live2D SDK terms before redistribution or publishing.

## 8. Android performance constraints

Target device class: ARM64 Android phone with 8 GB RAM. Keep renderer isolated from LLM inference.
- Use one render loop per visible avatar surface.
- Pause or throttle when not visible/backgrounded.
- Avoid per-frame object allocations.
- Release textures, native handles and renderer resources on disposal.
- Never block the UI thread with model loading or asset I/O.
- Gracefully fall back to a static avatar if model load/render fails.
- Chat, history, memory, local inference and API providers must continue working if avatar is disabled or broken.
- Do not run expensive tracking or inference continuously just to animate idle.

## 9. Asset readiness checklist

- [ ] Original reference image available at full resolution.
- [ ] Layered PSD authored; no flattened-only source.
- [ ] Occluded regions painted behind moving parts.
- [ ] Left/right parts separated.
- [ ] Eye open/closed artwork prepared.
- [ ] Mouth shapes prepared.
- [ ] Hair strands and twin-tails separated.
- [ ] Full-body pivots and overlap checked.
- [ ] Layer manifest exported.
- [ ] Cubism model authored and exported by a compatible editor.
- [ ] Exported model validated in runtime.
- [ ] Final parameter/part manifest checked into project.

## 10. Important production truth

Termux/Android can manage source files, run scripts, Git, builds and CI workflows, but it does not itself provide the official Cubism Editor authoring environment. Do not claim full Cubism rigging has been completed until a valid Cubism model has actually been authored and validated. If no Android-compatible authoring tool can produce the required Cubism export, keep rigging as an external asset-production blocker and continue only with independent Android renderer work that can be verified.
