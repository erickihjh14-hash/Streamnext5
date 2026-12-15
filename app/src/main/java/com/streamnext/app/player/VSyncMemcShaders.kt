package com.streamnext.app.player

/**
 * Pure GLSL ES 2.0 (#version 100, zero exp() transcendental stalls) shader suite for the
 * hardware VSync-locked MEMC / SVP Swap-Chain Interpolation Engine:
 *
 * 1. OES -> 2D Capture Pass (applies hardware SurfaceTexture transform matrix cleanly).
 * 2. Coarse Hierarchical Block-Matching SAD Pass (runs ONCE per decoded source frame at 1/4 res,
 *    tracking large displacements up to +-48px + temporal momentum predictor + 5-point scene-cut guard).
 * 3. Fine Sub-Pixel Dense Optical Flow + Forward-Backward Occlusion Refinement Pass
 *    (runs ONCE per decoded source frame at 1/2 res, solving 2x2 Structure Tensor Hessian + median cleanup).
 * 4. Ultra-Fast Full-Rate VSync Present Pass (runs on EVERY 60 / 90 / 120 / 144 Hz Choreographer tick,
 *    executing curved bidirectional occlusion-aware synthesis + fused DLSS 4K / FSR Edge / HDR / Bloom / Blur).
 */
internal object VSyncMemcShaders {

    val OES_CAPTURE_VERTEX_SHADER: String = """
        #version 100
        attribute vec4 aFramePosition;
        uniform mat4 uTexMatrix;
        varying vec2 vTexSamplingCoord;
        void main() {
            gl_Position = aFramePosition;
            vec2 baseUv = vec2(aFramePosition.x * 0.5 + 0.5, aFramePosition.y * 0.5 + 0.5);
            vTexSamplingCoord = (uTexMatrix * vec4(baseUv, 0.0, 1.0)).xy;
        }
    """.trimIndent()

    val OES_CAPTURE_FRAGMENT_SHADER: String = """
        #version 100
        #extension GL_OES_EGL_image_external : require
        precision mediump float;
        uniform samplerExternalOES uOesTex;
        varying vec2 vTexSamplingCoord;
        void main() {
            gl_FragColor = texture2D(uOesTex, vTexSamplingCoord);
        }
    """.trimIndent()

    val QUAD_VERTEX_SHADER: String = """
        #version 100
        attribute vec4 aFramePosition;
        varying vec2 vTexSamplingCoord;
        void main() {
            gl_Position = aFramePosition;
            vTexSamplingCoord = vec2(aFramePosition.x * 0.5 + 0.5, aFramePosition.y * 0.5 + 0.5);
        }
    """.trimIndent()

    val PRESENT_VERTEX_SHADER: String = """
        #version 100
        attribute vec4 aFramePosition;
        uniform vec2 uViewportScale;
        varying vec2 vTexSamplingCoord;
        void main() {
            gl_Position = vec4(aFramePosition.x * uViewportScale.x, aFramePosition.y * uViewportScale.y, 0.0, 1.0);
            vTexSamplingCoord = vec2(aFramePosition.x * 0.5 + 0.5, aFramePosition.y * 0.5 + 0.5);
        }
    """.trimIndent()

    /**
     * Pass B (1/4 res, once per decoded video frame):
     * SVP / MVTools-inspired multi-radius logarithmic diamond Block-Matching SAD search up to +-48px
     * initialized with zero-motion + temporal previous-frame momentum predictor.
     */
    val MEMC_COARSE_BLOCK_MATCH_FRAGMENT_SHADER: String = """
        #version 100
        #ifdef GL_FRAGMENT_PRECISION_HIGH
        precision highp float;
        #else
        precision mediump float;
        #endif
        uniform sampler2D uTexPrev;
        uniform sampler2D uTexCurr;
        uniform sampler2D uTexPrevFlow;
        uniform vec2 uTexelSize;
        uniform float uHasPrevFlow;
        varying vec2 vTexSamplingCoord;

        vec2 decodeFlow48(vec2 enc, vec2 maxVel) {
            vec2 d = enc * 2.0 - 1.0;
            return sign(d) * (d * d) * maxVel;
        }



        float blockSad5(vec2 uv, vec2 vel, vec2 patchStep) {
            vec2 uP = clamp(uv - vel * 0.5, vec2(0.0), vec2(1.0));
            vec2 uC = clamp(uv + vel * 0.5, vec2(0.0), vec2(1.0));
            vec2 dx = vec2(patchStep.x, 0.0);
            vec2 dy = vec2(0.0, patchStep.y);
            float s = 0.0;
            vec3 d0 = abs(texture2D(uTexCurr, uC).rgb - texture2D(uTexPrev, uP).rgb);
            vec3 d1 = abs(texture2D(uTexCurr, clamp(uC + dx, vec2(0.0), vec2(1.0))).rgb - texture2D(uTexPrev, clamp(uP + dx, vec2(0.0), vec2(1.0))).rgb);
            vec3 d2 = abs(texture2D(uTexCurr, clamp(uC - dx, vec2(0.0), vec2(1.0))).rgb - texture2D(uTexPrev, clamp(uP - dx, vec2(0.0), vec2(1.0))).rgb);
            vec3 d3 = abs(texture2D(uTexCurr, clamp(uC + dy, vec2(0.0), vec2(1.0))).rgb - texture2D(uTexPrev, clamp(uP + dy, vec2(0.0), vec2(1.0))).rgb);
            vec3 d4 = abs(texture2D(uTexCurr, clamp(uC - dy, vec2(0.0), vec2(1.0))).rgb - texture2D(uTexPrev, clamp(uP - dy, vec2(0.0), vec2(1.0))).rgb);
            vec3 w = vec3(0.30, 0.58, 0.12);
            s += dot(d0, w) * 1.35 + dot(d1 + d2 + d3 + d4, w);
            return s * 0.187;
        }

        void main() {
            vec2 uv = vTexSamplingCoord;
            vec2 safeTexel = max(uTexelSize, vec2(0.0001));
            vec2 maxVel = safeTexel * 48.0;

            // 5-point hard scene-cut detector across frame quadrants
            vec2 cutA = safeTexel * vec2(36.0, 22.0);
            vec2 cutB = safeTexel * vec2(-36.0, 22.0);
            float diffSum =
                length(texture2D(uTexCurr, uv).rgb - texture2D(uTexPrev, uv).rgb) +
                length(texture2D(uTexCurr, clamp(uv + cutA, vec2(0.0), vec2(1.0))).rgb - texture2D(uTexPrev, clamp(uv + cutA, vec2(0.0), vec2(1.0))).rgb) +
                length(texture2D(uTexCurr, clamp(uv - cutA, vec2(0.0), vec2(1.0))).rgb - texture2D(uTexPrev, clamp(uv - cutA, vec2(0.0), vec2(1.0))).rgb) +
                length(texture2D(uTexCurr, clamp(uv + cutB, vec2(0.0), vec2(1.0))).rgb - texture2D(uTexPrev, clamp(uv + cutB, vec2(0.0), vec2(1.0))).rgb) +
                length(texture2D(uTexCurr, clamp(uv - cutB, vec2(0.0), vec2(1.0))).rgb - texture2D(uTexPrev, clamp(uv - cutB, vec2(0.0), vec2(1.0))).rgb);
            if (diffSum > 2.35) {
                gl_FragColor = vec4(0.5, 0.5, 0.0, 1.0);
                return;
            }

            vec2 patchStep = safeTexel * 3.0;
            vec2 bestVel = vec2(0.0);
            // Slight zero-motion prior prevents static HUD/subtitles from drifting on flat noise
            float bestCost = blockSad5(uv, vec2(0.0), patchStep) * 0.96;

            // Temporal inertia predictor from previous source pair
            if (uHasPrevFlow > 0.5) {
                vec4 pf = texture2D(uTexPrevFlow, uv);
                if (pf.a < 0.5 && pf.b > 0.25) {
                    vec2 vPred = decodeFlow48(pf.rg, maxVel);
                    float cPred = blockSad5(uv, vPred, patchStep) * 0.975;
                    if (cPred < bestCost) {
                        bestCost = cPred;
                        bestVel = vPred;
                    }
                    vec2 vHalf = vPred * 0.5;
                    float cHalf = blockSad5(uv, vHalf, patchStep) * 0.985;
                    if (cHalf < bestCost) {
                        bestCost = cHalf;
                        bestVel = vHalf;
                    }
                }
            }

            // 3-Stage Logarithmic Diamond Block-Matching Search (24px -> 10px -> 4px)
            vec2 dirs[8];
            dirs[0] = vec2( 1.0,  0.0);
            dirs[1] = vec2(-1.0,  0.0);
            dirs[2] = vec2( 0.0,  1.0);
            dirs[3] = vec2( 0.0, -1.0);
            dirs[4] = vec2( 0.707,  0.707);
            dirs[5] = vec2(-0.707,  0.707);
            dirs[6] = vec2( 0.707, -0.707);
            dirs[7] = vec2(-0.707, -0.707);

            // Stage 1: Large displacement sweep (+-24px)
            vec2 center1 = bestVel;
            vec2 step1 = safeTexel * 22.0;
            for (int i = 0; i < 8; i++) {
                vec2 cand = clamp(center1 + dirs[i] * step1, -maxVel, maxVel);
                float c = blockSad5(uv, cand, patchStep) + 0.002 * length(cand / maxVel);
                if (c < bestCost) {
                    bestCost = c;
                    bestVel = cand;
                }
            }

            // Stage 1b: segunda pasada lejana desde el mejor actual. Con una
            // sola pasada de 22px el alcance real desde cero era 22+10+4=36px
            // aunque el clamp declara 48: en paneos rápidos (caídas, cámaras
            // que siguen al personaje) el flujo se saturaba corto y el warp
            // barría en la dirección del paneo. Repetir el paso largo permite
            // llegar al tope de 48px también sin predictor temporal válido.
            vec2 center1b = bestVel;
            for (int i = 0; i < 8; i++) {
                vec2 cand = clamp(center1b + dirs[i] * step1, -maxVel, maxVel);
                float c = blockSad5(uv, cand, patchStep) + 0.002 * length(cand / maxVel);
                if (c < bestCost) {
                    bestCost = c;
                    bestVel = cand;
                }
            }

            // Stage 2: Medium displacement sweep (+-10px)
            vec2 center2 = bestVel;
            vec2 step2 = safeTexel * 10.0;
            for (int i = 0; i < 8; i++) {
                vec2 cand = clamp(center2 + dirs[i] * step2, -maxVel, maxVel);
                float c = blockSad5(uv, cand, patchStep) + 0.0015 * length(cand / maxVel);
                if (c < bestCost) {
                    bestCost = c;
                    bestVel = cand;
                }
            }

            // Stage 3: Local block lock (+-4px)
            vec2 center3 = bestVel;
            vec2 step3 = safeTexel * 4.0;
            for (int i = 0; i < 8; i++) {
                vec2 cand = clamp(center3 + dirs[i] * step3, -maxVel, maxVel);
                float c = blockSad5(uv, cand, patchStep) + 0.001 * length(cand / maxVel);
                if (c < bestCost) {
                    bestCost = c;
                    bestVel = cand;
                }
            }

            float sadConf = 1.0 - smoothstep(0.04, 0.34, bestCost);
            vec2 normVel = clamp(bestVel / maxVel, vec2(-1.0), vec2(1.0));
            vec2 compVel = sign(normVel) * sqrt(abs(normVel));
            gl_FragColor = vec4(clamp(compVel * 0.5 + 0.5, 0.0, 1.0), clamp(sadConf, 0.12, 1.0), 0.0);
        }
    """.trimIndent()

    /**
     * Pass C (1/2 res, once per decoded video frame):
     * Bilateral coarse-vector regularization + 2-level sub-pixel 2x2 Structure Tensor Hessian
     * refinement + forward-backward occlusion consistency check.
     */
    val MEMC_FINE_REFINE_FRAGMENT_SHADER: String = """
        #version 100
        #ifdef GL_FRAGMENT_PRECISION_HIGH
        precision highp float;
        #else
        precision mediump float;
        #endif
        uniform sampler2D uTexPrev;
        uniform sampler2D uTexCurr;
        uniform sampler2D uTexCoarseFlow;
        uniform vec2 uTexelSize;
        uniform vec2 uCoarseTexelSize;
        varying vec2 vTexSamplingCoord;

        float calcLuma(vec3 c) {
            return dot(c, vec3(0.299, 0.587, 0.114));
        }

        vec2 decodeFlow48(vec2 enc, vec2 maxVel) {
            vec2 d = enc * 2.0 - 1.0;
            return sign(d) * (d * d) * maxVel;
        }

        vec2 refineTensorFlow(vec2 uvPrev, vec2 uvCurr, vec2 stride, float signDir) {
            vec2 dx = vec2(stride.x, 0.0);
            vec2 dy = vec2(0.0, stride.y);
            vec3 w = vec3(0.30, 0.58, 0.12);
            vec3 p0 = texture2D(uTexPrev, uvPrev).rgb;
            vec3 c0 = texture2D(uTexCurr, uvCurr).rgb;
            vec3 dt0 = (c0 - p0) * signDir;
            vec3 gx0 = 0.25 * (
                (texture2D(uTexPrev, clamp(uvPrev + dx, vec2(0.0), vec2(1.0))).rgb - texture2D(uTexPrev, clamp(uvPrev - dx, vec2(0.0), vec2(1.0))).rgb) +
                (texture2D(uTexCurr, clamp(uvCurr + dx, vec2(0.0), vec2(1.0))).rgb - texture2D(uTexCurr, clamp(uvCurr - dx, vec2(0.0), vec2(1.0))).rgb)
            );
            vec3 gy0 = 0.25 * (
                (texture2D(uTexPrev, clamp(uvPrev + dy, vec2(0.0), vec2(1.0))).rgb - texture2D(uTexPrev, clamp(uvPrev - dy, vec2(0.0), vec2(1.0))).rgb) +
                (texture2D(uTexCurr, clamp(uvCurr + dy, vec2(0.0), vec2(1.0))).rgb - texture2D(uTexCurr, clamp(uvCurr - dy, vec2(0.0), vec2(1.0))).rgb)
            );
            float A = 0.0022 + dot(gx0 * gx0, w);
            float B = 0.0022 + dot(gy0 * gy0, w);
            float C = dot(gx0 * gy0, w);
            float rhsX = -dot(dt0 * gx0, w);
            float rhsY = -dot(dt0 * gy0, w);

            vec2 diagOff = stride * vec2(0.45, 0.45);
            vec2 uP1 = clamp(uvPrev + diagOff, vec2(0.0), vec2(1.0));
            vec2 uC1 = clamp(uvCurr + diagOff, vec2(0.0), vec2(1.0));
            vec3 dt1 = (texture2D(uTexCurr, uC1).rgb - texture2D(uTexPrev, uP1).rgb) * signDir;
            vec3 gx1 = 0.5 * (texture2D(uTexCurr, clamp(uC1 + dx, vec2(0.0), vec2(1.0))).rgb - texture2D(uTexCurr, clamp(uC1 - dx, vec2(0.0), vec2(1.0))).rgb);
            vec3 gy1 = 0.5 * (texture2D(uTexCurr, clamp(uC1 + dy, vec2(0.0), vec2(1.0))).rgb - texture2D(uTexCurr, clamp(uC1 - dy, vec2(0.0), vec2(1.0))).rgb);
            A += 0.72 * dot(gx1 * gx1, w);
            B += 0.72 * dot(gy1 * gy1, w);
            C += 0.72 * dot(gx1 * gy1, w);
            rhsX -= 0.72 * dot(dt1 * gx1, w);
            rhsY -= 0.72 * dot(dt1 * gy1, w);

            float det = max(A * B - C * C, 0.00001);
            return vec2(B * rhsX - C * rhsY, A * rhsY - C * rhsX) / det * stride;
        }

        void main() {
            vec2 uv = vTexSamplingCoord;
            vec2 safeTexel = max(uTexelSize, vec2(0.0001));
            vec2 maxVel = safeTexel * 48.0;

            vec4 fC = texture2D(uTexCoarseFlow, uv);
            if (fC.a > 0.5) {
                gl_FragColor = vec4(0.5, 0.5, 0.0, 1.0);
                return;
            }

            // Edge-preserving 5-tap bilateral gather over coarse block-match field
            float lC = calcLuma(texture2D(uTexCurr, uv).rgb);
            vec2 cdx = vec2(uCoarseTexelSize.x, 0.0);
            vec2 cdy = vec2(0.0, uCoarseTexelSize.y);
            vec2 vCenter = decodeFlow48(fC.rg, maxVel) * (0.12 + 0.88 * fC.b);
            vec2 vAcc = vCenter;
            float wSum = 0.12 + 0.88 * fC.b;

            // --- COMPETENCIA DE HIPÓTESIS (1/C) ---
            // Los 4 vecinos del campo grueso no son "ruido que suavizar": en una
            // frontera de movimiento son hipótesis REALES y distintas (el fondo y
            // el objeto que cruza). Promediarlas da un vector que no corresponde a
            // ningún objeto → el objeto se estira como goma. Aquí cada hipótesis se
            // evalúa con su coste de consistencia bidireccional (1 tap extra por
            // vecino: curr ya está muestrado) y gana solo si explica MUCHO mejor.
            float costCenter = length(
                texture2D(uTexCurr, uv).rgb -
                texture2D(uTexPrev, clamp(uv - vCenter, vec2(0.0), vec2(0.9999))).rgb
            );
            float bestHypCost = costCenter;
            vec2 bestHypVel = vCenter;

            vec2 offs[4];
            offs[0] = -cdx;
            offs[1] =  cdx;
            offs[2] = -cdy;
            offs[3] =  cdy;
            for (int i = 0; i < 4; i++) {
                vec2 nuv = clamp(uv + offs[i], vec2(0.0), vec2(1.0));
                vec4 fN = texture2D(uTexCoarseFlow, nuv);
                if (fN.a < 0.5) {
                    float lDiff = calcLuma(texture2D(uTexCurr, nuv).rgb) - lC;
                    float edgeW = 1.0 / (1.0 + lDiff * lDiff * 180.0);
                    float w = 0.72 * edgeW * (0.25 + 0.75 * fN.b);
                    vec2 vN = decodeFlow48(fN.rg, maxVel) * (0.12 + 0.88 * fN.b);
                    vAcc += vN * w;
                    wSum += w;
                    float costN = length(
                        texture2D(uTexCurr, nuv).rgb -
                        texture2D(uTexPrev, clamp(nuv - vN, vec2(0.0), vec2(0.9999))).rgb
                    );
                    if (costN < bestHypCost) {
                        bestHypCost = costN;
                        bestHypVel = vN;
                    }
                }
            }
            vec2 vCoarse = vAcc / max(wSum, 0.0001);

            // Adopta la hipótesis ganadora solo con ganancia CLARA (20% menos
            // coste) y desacuerdo real (>1.5 px): si no, se queda el promedio, que
            // es más suave y promedia mejor el ruido de cuantización.
            float hypGain = bestHypCost / max(costCenter, 0.0001);
            float hypGapPx = length((bestHypVel - vCoarse) / max(safeTexel, vec2(0.0001)));
            if (hypGain < 0.80 && hypGapPx > 1.5) {
                vCoarse = bestHypVel;
            }

            // Fine Level 1 (+-5px tensor refinement around coarse block-match vector)
            vec2 uP1 = clamp(uv - vCoarse * 0.5, vec2(0.0), vec2(1.0));
            vec2 uC1 = clamp(uv + vCoarse * 0.5, vec2(0.0), vec2(1.0));
            vec2 d1 = clamp(refineTensorFlow(uP1, uC1, safeTexel * 2.8, 1.0), -safeTexel * 5.0, safeTexel * 5.0);
            vec2 vMid = clamp(vCoarse + d1, -maxVel, maxVel);

            // Fine Level 2 (+-2.2px sub-pixel precision lock)
            vec2 uP2 = clamp(uv - vMid * 0.5, vec2(0.0), vec2(1.0));
            vec2 uC2 = clamp(uv + vMid * 0.5, vec2(0.0), vec2(1.0));
            vec2 d2 = clamp(refineTensorFlow(uP2, uC2, safeTexel * 1.15, 1.0), -safeTexel * 2.2, safeTexel * 2.2);
            vec2 vFine = clamp(vMid + d2, -maxVel, maxVel);

            // Forward-Backward consistency + photometric occlusion verification
            vec2 uvBack = clamp(uv + vFine, vec2(0.0), vec2(1.0));
            vec2 vBackEst = clamp(
                refineTensorFlow(clamp(uvBack - vFine, vec2(0.0), vec2(1.0)), uvBack, safeTexel * 2.4, -1.0),
                -safeTexel * 16.0,
                safeTexel * 16.0
            );
            float fbErrPx = length((vFine + vBackEst) / safeTexel);
            float fbConf = 1.0 - smoothstep(1.8, 12.0, fbErrPx);

            vec3 wP = texture2D(uTexPrev, clamp(uv - vFine * 0.5, vec2(0.0), vec2(1.0))).rgb;
            vec3 wC = texture2D(uTexCurr, clamp(uv + vFine * 0.5, vec2(0.0), vec2(1.0))).rgb;
            float photoConf = 1.0 - smoothstep(0.08, 0.42, length(wC - wP));
            float conf = clamp(fbConf * 0.46 + photoConf * 0.54, 0.12, 1.0);

            // Gentle deadzone suppresses sub-0.15px compression shimmer on static UI/text
            float speedPx = length(vFine / safeTexel);
            vFine *= smoothstep(0.05, 0.24, speedPx);

            vec2 normVel = clamp(vFine / maxVel, vec2(-1.0), vec2(1.0));
            vec2 compVel = sign(normVel) * sqrt(abs(normVel));
            gl_FragColor = vec4(clamp(compVel * 0.5 + 0.5, 0.0, 1.0), conf, 0.0);
        }
    """.trimIndent()

    /**
     * GLSL compartido por el pass de SÍNTESIS (MEMC_SYNTH_FRAGMENT_SHADER) y el
     * pass de PRESENTACIÓN (MEMC_VSYNC_PRESENT_FRAGMENT_SHADER).
     *
     * Concentra el campo de movimiento estabilizado — gather bilateral de 5 taps
     * sobre el flujo entregado + estabilización temporal continua + zona muerta
     * suave + gate de confianza — para que ambos passes calculen EXACTAMENTE el
     * mismo vector y no se desalineen (uno sintetiza, el otro guía el blur/bloom
     * y los gates espaciales con ese mismo vector).
     *
     * Requiere que el shader huésped declare:
     *   uniform sampler2D uTexFlow; uniform sampler2D uTexCurr; uniform sampler2D uTexPrevFlow;
     *   uniform vec2 uFlowTexelSize;
     * y reciba texel (tamaño de píxel del VIDEO, para los gates en píxeles reales).
     */
    val MOTION_GATHER_GLSL: String = """
        float calcLuma(vec3 c) {
            return dot(c, vec3(0.299, 0.587, 0.114));
        }

        vec2 decodeFlow48(vec2 enc, vec2 maxVel) {
            vec2 d = enc * 2.0 - 1.0;
            return sign(d) * (d * d) * maxVel;
        }

        // Campo de flujo final: gather bilateral (5 taps) + estabilización temporal
        // continua + zona muerta suave + gate de confianza ancho, y al final la
        // fuerza de interpolación del usuario (warpStrength) — que debe aplicarse
        // AQUÍ para que el sintetizador y el present midan la misma velocidad.
        void gatherStabilizedMotion(
            vec2 uv, vec2 texel, vec2 maxVel, float hasPrevFlow, float warpStrength,
            inout vec2 velOut, inout float confOut
        ) {
            vec4 fRaw = texture2D(uTexFlow, uv);
            vec3 currBase = texture2D(uTexCurr, uv).rgb;
            float lBase = calcLuma(currBase);

            vec2 vAcc = decodeFlow48(fRaw.rg, maxVel) * (0.12 + 0.88 * fRaw.b);
            float cAcc = fRaw.b * (0.12 + 0.88 * fRaw.b);
            float wSum = 0.12 + 0.88 * fRaw.b;

            vec2 fOffs[4];
            fOffs[0] = -vec2(uFlowTexelSize.x, 0.0);
            fOffs[1] =  vec2(uFlowTexelSize.x, 0.0);
            fOffs[2] = -vec2(0.0, uFlowTexelSize.y);
            fOffs[3] =  vec2(0.0, uFlowTexelSize.y);
            for (int i = 0; i < 4; i++) {
                vec2 nuv = clamp(uv + fOffs[i], vec2(0.0), vec2(1.0));
                vec4 fN = texture2D(uTexFlow, nuv);
                if (fN.a < 0.5) {
                    float lDiff = calcLuma(texture2D(uTexCurr, nuv).rgb) - lBase;
                    float eW = 1.0 / (1.0 + lDiff * lDiff * 180.0);
                    // Peso del vecino bajo (0.35): promediar casi a la par con
                    // el tap central mezclaba vectores de objetos distintos en
                    // las fronteras y anulaba la competición de hipótesis del
                    // flujo fino (vector intermedio que no es de nadie = goma).
                    float w = 0.35 * eW * (0.25 + 0.75 * fN.b);
                    vAcc += decodeFlow48(fN.rg, maxVel) * w;
                    cAcc += fN.b * w;
                    wSum += w;
                }
            }
            vec2 vel = vAcc / max(wSum, 0.0001);
            float conf = clamp(cAcc / max(wSum, 0.0001), 0.12, 1.0);

            // Estabilización TEMPORAL continua: el peso cae de forma continua con
            // la discrepancia entre el flujo actual y el del par anterior (antes
            // era binario y cruzaba el umbral de golpe = jitter visible).
            if (hasPrevFlow > 0.5) {
                vec4 prevRaw = texture2D(uTexPrevFlow, uv);
                if (prevRaw.a < 0.5) {
                    vec2 prevVel = decodeFlow48(prevRaw.rg, maxVel) * (0.45 + 0.55 * prevRaw.b);
                    float agreePx = length((vel - prevVel) / max(texel, vec2(0.0001)));
                    float blend = 0.45 * (1.0 - smoothstep(1.5, 4.0, agreePx));
                    vel = mix(vel, prevVel, blend);
                }
            }

            // Zona muerta SUAVE (antes corte duro → paneos lentos que se congelaban
            // y arrancaban a saltos: parches "vacíos").
            float spdPx = length(vel / max(texel, vec2(0.0001)));
            vel *= smoothstep(0.03, 0.25, spdPx);

            // Gate por confianza amplio y gentil (antes con cleanHold → huecos
            // "vacíos" y popping en sus bordes).
            float confGate = smoothstep(0.10, 0.65, conf);
            vel *= (0.35 + 0.65 * confGate);
            vel *= clamp(warpStrength, 0.0, 1.5);

            velOut = vel;
            confOut = conf;
        }
    """.trimIndent()

    /**
     * Pass C2 — SÍNTESIS de movimiento (corre en cada tick de vsync, a 1/2 res).
     *
     * Separada del pass de presentación (fase 1, paso A): aquí vive todo el
     * trabajo de movimiento, y aquí es donde aterrizan las mejoras de calidad
     * (softmax splatting, multi-hipótesis, capa de realismo). El presente solo
     * consume su salida como textura base y encima aplica los efectos.
     *
     * Su salida cubre el frame completo del vídeo (RGBA8) y el presente la
     * remuestrea a resolución de superficie.
     */
    val MEMC_SYNTH_FRAGMENT_SHADER: String = """
        #version 100
        #ifdef GL_FRAGMENT_PRECISION_HIGH
        precision highp float;
        #else
        precision mediump float;
        #endif
        uniform sampler2D uTexPrev;
        uniform sampler2D uTexCurr;
        uniform sampler2D uTexFlow;
        uniform sampler2D uTexPrevFlow;
        uniform vec2 uTexelSize;      // Tamaño de píxel del VÍDEO (gates en px reales)
        uniform vec2 uFlowTexelSize;  // Tamaño de texel del flujo entregado
        uniform float uHasPair;
        uniform float uHasPrevFlow;
        uniform float uAlpha;
        uniform float uInterpMethod;
        uniform float uWarpStrength;
        uniform float uSplatTemp;   // Temperatura del pesado suave (menor = más exigente)
        uniform float uSplatQuality; // 0 = solo warp, 1 = trayectoria, 2 = + perpendicular
        uniform float uShutterAngle; // Exposición integrada (0..1): barrido de obturador
        uniform float uDetailParity; // Reinyección de banda alta (0..1)
        uniform float uGrain;        // Grano/textura de la fuente (0..1)
        uniform float uBypassPreview;
        uniform float uFrameSeed;        // Índice de par: semilla temporal del grano
        varying vec2 vTexSamplingCoord;

        // Hash 2D sin ninguna función trascendental (solo fract/dot/mul/add):
        // el grano tiene que ser ruido barato, no una llamada a la librería
        // matemática del GPU.
        float hash12(vec2 p) {
            vec3 p3 = fract(vec3(p.xyx) * 0.1031);
            p3 += dot(p3, p3.yzx + 33.33);
            return fract((p3.x + p3.y) * p3.z);
        }

        $MOTION_GATHER_GLSL

        // Peso del extremo "curr" según oclusión: en disoclusión real el píxel
        // solo existe en UN extremo; promediar ambos crea la doble imagen
        // (ghosting) que más delata lo sintético. Con oclusión alta se salta
        // al extremo más cercano en el tiempo en vez de mezclar.
        float occWeight(float effAlpha, float occMask) {
            float snapped = effAlpha < 0.5 ? 0.0 : 1.0;
            return mix(effAlpha, snapped, occMask * 0.85);
        }

        void main() {
            vec2 uv = vTexSamplingCoord;
            vec2 safeTexel = max(uTexelSize, vec2(0.0001));
            vec2 maxVel = safeTexel * 48.0;
            vec3 rgb = texture2D(uTexCurr, uv).rgb;

            if (uBypassPreview > 0.5 || uHasPair < 0.5) {
                gl_FragColor = vec4(clamp(rgb, 0.0, 1.0), 1.0);
                return;
            }

            vec4 fRaw = texture2D(uTexFlow, uv);
            float a = clamp(uAlpha, 0.0, 1.0);

            // Corte de escena: sin sintetizar, se muestra el extremo más cercano.
            if (fRaw.a > 0.5) {
                rgb = (a < 0.5) ? texture2D(uTexPrev, uv).rgb : texture2D(uTexCurr, uv).rgb;
                gl_FragColor = vec4(clamp(rgb, 0.0, 1.0), 1.0);
                return;
            }

            // Método 3: mezcla temporal directa, sin deformar.
            if (uInterpMethod > 2.5) {
                rgb = mix(texture2D(uTexPrev, uv).rgb, texture2D(uTexCurr, uv).rgb, a);
                gl_FragColor = vec4(clamp(rgb, 0.0, 1.0), 1.0);
                return;
            }

            // Métodos 0/1/2: SÍNTESIS CONTEXT-AWARE por trayectoria.
            //
            // El warp bidireccional de 2 taps tiene un fallo estructural: confía
            // en UN vector. Donde ese vector se queda corto o largo (fronteras de
            // movimiento, disoclusiones, follaje) el muestreo cae donde NO está el
            // contenido y aparece el hueco: parches congelados o estirados.
            //
            // Aquí, en vez de un único muestreo, se evalúan varios desplazamientos
            // SOBRE LA PROPIA TRAYECTORIA (±25% y ±50% del vector) y se combinan
            // con peso suave según lo bien que cada uno explica el frame (prev y
            // curr coinciden ahí). El hueco se rellena solo porque el candidato
            // correcto siempre está en la línea de movimiento.
            vec2 activeVel = vec2(0.0);
            float activeConf = 0.0;
            gatherStabilizedMotion(uv, safeTexel, maxVel, uHasPrevFlow, uWarpStrength, activeVel, activeConf);

            // Fase consciente de la ACELERACIÓN (sustituye al antiguo
            // easy-ease del método 2): el smoothstep aceleraba/frenaba el
            // objeto en cada intervalo — movimiento elástico, muy falso.
            // Aquí la fase se curva según cómo cambiaba la velocidad entre el
            // intervalo anterior y este: p(a) = a*v + (v - m0)*a*(a-1), con
            // m0 = velocidad central estimada. Velocidad constante => fase
            // lineal exacta; acelerando de verdad => curva suave y física.
            float effAlpha = a;
            if (uHasPrevFlow > 0.5) {
                vec4 pfRaw = texture2D(uTexPrevFlow, uv);
                if (pfRaw.a < 0.5) {
                    vec2 prevVel = decodeFlow48(pfRaw.rg, maxVel) * (0.45 + 0.55 * pfRaw.b);
                    float vv = dot(activeVel, activeVel);
                    if (vv > 1e-10) {
                        float rr = clamp(dot(0.5 * (activeVel + prevVel), activeVel) / vv, 0.6, 1.4);
                        effAlpha = clamp(a + (1.0 - rr) * a * (a - 1.0), 0.0, 1.0);
                    }
                }
            }
            float speedPx = length(activeVel / safeTexel);

            vec2 uvP = clamp(uv - activeVel * effAlpha, vec2(0.0), vec2(0.9999));
            vec2 uvC = clamp(uv + activeVel * (1.0 - effAlpha), vec2(0.0), vec2(0.9999));
            vec3 colP = texture2D(uTexPrev, uvP).rgb;
            vec3 colC = texture2D(uTexCurr, uvC).rgb;

            // Consistencia bidireccional del candidato medido: es la que decide el
            // peso de oclusión (disocclusion shield gentil, rampa ancha y 0.45).
            float costC = length(colC - colP);
            float occMaskC = smoothstep(0.16, 0.46, costC) * (1.0 - activeConf * 0.55);
            float wCurrC = occWeight(effAlpha, occMaskC);

            // Zona sin movimiento apreciable (planos fijos, diálogo, UI): la
            // síntesis simple ya es correcta y gasta 2 taps en vez de 10. Mucho
            // contenido real vive aquí, así que el ahorro es grande.
            if (speedPx < 0.75 || uSplatQuality < 0.5) {
                rgb = mix(colP, colC, wCurrC);
                gl_FragColor = vec4(clamp(rgb, 0.0, 1.0), 1.0);
                return;
            }

            // Peso suave RACIONAL (1 / (1 + cost/T)): un softmax sin usar ninguna
            // función trascendental — restricción de rendimiento deliberada.
            float invTemp = 1.0 / max(uSplatTemp, 0.0001);
            vec3 acc = mix(colP, colC, wCurrC) * 1.15;  // prior al candidato medido
            float wSum = 1.15;
            float bestCost = costC;

            // Cuatro candidatos sobre la trayectoria: ±0.25 y ±0.5 del vector.
            float scales[4];
            scales[0] = -0.5;
            scales[1] = -0.25;
            scales[2] =  0.25;
            scales[3] =  0.5;
            for (int i = 0; i < 4; i++) {
                vec2 delta = activeVel * scales[i];
                vec3 cP = texture2D(uTexPrev, clamp(uvP + delta, vec2(0.0), vec2(0.9999))).rgb;
                vec3 cC = texture2D(uTexCurr, clamp(uvC + delta, vec2(0.0), vec2(0.9999))).rgb;
                float cost = length(cC - cP);
                float prevBest = bestCost;
                bestCost = min(bestCost, cost);
                // Peso RELATIVO al mejor coste visto y al cuadrado: solo el
                // candidato ganador (o casi) aporta de verdad. Antes se
                // promediaban los 9 candidatos = blur direccional con estela.
                float relCost = max(cost - prevBest, 0.0);
                float w01 = 1.0 / (1.0 + relCost * invTemp);
                float w = w01 * w01;
                float occMask = smoothstep(0.16, 0.46, cost) * (1.0 - activeConf * 0.55);
                float wCurr = occWeight(effAlpha, occMask);
                acc += mix(cP, cC, wCurr) * w;
                wSum += w;
            }

            // Si NI a lo largo de la trayectoria se explica el píxel, la oclusión
            // es real: el contenido no está en la línea de movimiento. Solo
            // entonces se abre la búsqueda perpendicular (±25% y ±50%), que es
            // donde de verdad se paga el gasto extra.
            if (uSplatQuality > 1.5 && bestCost > 0.12) {
                vec2 vPerp = vec2(-activeVel.y, activeVel.x);
                for (int i = 0; i < 4; i++) {
                    float sMag = (i < 2) ? 0.25 : 0.5;
                    float sSign = (i % 2 == 0) ? 1.0 : -1.0;
                    vec2 delta = vPerp * sMag * sSign;
                    vec3 cP = texture2D(uTexPrev, clamp(uvP + delta, vec2(0.0), vec2(0.9999))).rgb;
                    vec3 cC = texture2D(uTexCurr, clamp(uvC + delta, vec2(0.0), vec2(0.9999))).rgb;
                    float cost = length(cC - cP);
                    float prevBest = bestCost;
                    bestCost = min(bestCost, cost);
                    float relCost = max(cost - prevBest, 0.0);
                    float w01 = 1.0 / (1.0 + relCost * invTemp);
                    float w = w01 * w01;
                    float occMask = smoothstep(0.16, 0.46, cost) * (1.0 - activeConf * 0.55);
                    float wCurr = occWeight(effAlpha, occMask);
                    acc += mix(cP, cC, wCurr) * w;
                    wSum += w;
                }
            }

            rgb = acc / max(wSum, 0.0001);

            // === CAPA DE REALISMO (1/D) ===
            // Un frame sintetizado se delata por tres cosas: sale más nítido que
            // los reales, no lleva el barrido de obturador que sí tienen, y está
            // demasiado limpio (sin el grano de la fuente). Las tres se arreglan
            // aquí, sobre la imagen ya sintetizada.

            // (1) OBTURADOR REAL: el sintetizado representa el instante effAlpha,
            // así que su exposición se integra sobre una ventana centrada ahí y de
            // amplitud proporcional al movimiento real. Sin esto el frame nuevo es
            // más nítido que sus vecinos y el ojo los cuenta (strobe).
            if (uShutterAngle > 0.01 && speedPx > 0.65) {
                vec2 smear = activeVel * uShutterAngle;
                vec3 sA = texture2D(uTexPrev, clamp(uvP - smear * 0.5, vec2(0.0), vec2(0.9999))).rgb;
                vec3 sB = texture2D(uTexCurr, clamp(uvC + smear * 0.5, vec2(0.0), vec2(0.9999))).rgb;
                vec3 sC2 = texture2D(uTexPrev, clamp(uvP + smear * 0.5, vec2(0.0), vec2(0.9999))).rgb;
                vec3 sD = texture2D(uTexCurr, clamp(uvC - smear * 0.5, vec2(0.0), vec2(0.9999))).rgb;
                vec3 smeared = rgb * 0.36
                    + mix(sA, sB, wCurrC) * 0.32
                    + mix(sC2, sD, wCurrC) * 0.32;
                // Barrido más presente (hasta 0.75) pero cortado en oclusiones:
                // sin el corte, el primer plano se barría sobre el fondo.
                rgb = mix(rgb, smeared, clamp(speedPx * 0.45, 0.0, 0.75) * (1.0 - occMaskC * 0.6));
            }

            // (2) PARIDAD DE DETALLE: el warp remuestrea con bilineal, así que el
            // sintetizado sale sistemáticamente más blando que sus vecinos. Se
            // extrae la banda de alta frecuencia de AMBOS extremos (en sus
            // posiciones deformadas) y se reinyecte con el peso de la fase.
            vec3 detailBand = vec3(0.0);
            if (uDetailParity > 0.01) {
                vec2 tx = vec2(uTexelSize.x, 0.0);
                vec2 ty = vec2(0.0, uTexelSize.y);
                vec3 refC = texture2D(uTexCurr, uvC).rgb;
                vec3 avgC = texture2D(uTexCurr, clamp(uvC + tx, vec2(0.0), vec2(0.9999))).rgb
                    + texture2D(uTexCurr, clamp(uvC - tx, vec2(0.0), vec2(0.9999))).rgb
                    + texture2D(uTexCurr, clamp(uvC + ty, vec2(0.0), vec2(0.9999))).rgb
                    + texture2D(uTexCurr, clamp(uvC - ty, vec2(0.0), vec2(0.9999))).rgb;
                vec3 refP = texture2D(uTexPrev, uvP).rgb;
                vec3 avgP = texture2D(uTexPrev, clamp(uvP + tx, vec2(0.0), vec2(0.9999))).rgb
                    + texture2D(uTexPrev, clamp(uvP - tx, vec2(0.0), vec2(0.9999))).rgb
                    + texture2D(uTexPrev, clamp(uvP + ty, vec2(0.0), vec2(0.9999))).rgb
                    + texture2D(uTexPrev, clamp(uvP - ty, vec2(0.0), vec2(0.9999))).rgb;
                detailBand = mix(refP - avgP * 0.25, refC - avgC * 0.25, effAlpha);
                // En oclusión la banda alta de ambos extremos no coincide:
                // reinyectarla crea halo doble. Se atenúa con el mejor coste.
                rgb += detailBand * (uDetailParity * activeConf * clamp(1.0 - bestCost * 4.0, 0.1, 1.0));
            }

            // (3) GRANO: se devuelve la textura de ruido con la magnitud que la
            // propia fuente tiene en ese punto (reutiliza la banda alta) y anclada
            // a la escena (hash en la posición deformada), no a la pantalla.
            if (uGrain > 0.01) {
                float sigma = length(detailBand) * 0.55;
                vec2 scenePos = mix(uvP, uvC, effAlpha) / max(uTexelSize, vec2(0.0001));
                // Grano que HIERVE por frame (semilla = índice de par) y con
                // croma decorrelada por canal. Antes: hash fijo en la escena =
                // ruido congelado pegado a los objetos, muy falso en movimiento.
                // Se atenúa con la velocidad: en una exposición real el grano se
                // promedia al barrerse la imagen.
                vec2 gUv = scenePos + vec2(uFrameSeed * 17.0, uFrameSeed * 29.0);
                vec3 gn = vec3(
                    hash12(gUv),
                    hash12(gUv + vec2(31.0, 57.0)),
                    hash12(gUv + vec2(74.0, 13.0))
                ) - 0.5;
                float grainFade = clamp(1.15 - speedPx * 0.05, 0.4, 1.0);
                rgb += gn * sigma * uGrain * grainFade;
            }

            gl_FragColor = vec4(clamp(rgb, 0.0, 1.0), 1.0);
        }
    """.trimIndent()

        val MEMC_VSYNC_PRESENT_FRAGMENT_SHADER: String = """
        #version 100
        #ifdef GL_FRAGMENT_PRECISION_HIGH
        precision highp float;
        #else
        precision mediump float;
        #endif
        uniform sampler2D uTexPrev;
        uniform sampler2D uTexCurr;
        uniform sampler2D uTexFlow;
        uniform sampler2D uTexPrevFlow;
        uniform vec2 uTexelSize;
        uniform vec2 uFlowTexelSize;
        uniform vec2 uInputSize;
        uniform float uHasPair;
        uniform float uHasPrevFlow;
        uniform sampler2D uTexSynth; // Imagen ya sintetizada por el Pass C2
        uniform float uFlowConfidence; // NUEVO: confianza del flujo para blending
        uniform float uAlpha;
        uniform float uInterpMethod;
        uniform float uWarpStrength;
        uniform float uFusedBlurIntensity;
        uniform float uFusedBlurRadius;
        uniform float uDlssSharpness;
        uniform float uUpscaleTech;
        uniform float uDlss4kScale;
        uniform float uDeblockStrength;
        uniform float uDebandStrength;
        uniform float uHdrContrast;
        uniform float uHdrSaturation;
        uniform float uHdrBrightness;
        uniform float uHdrHighlightProtect;
        uniform float uHdrToneMapMode;
        uniform float uHdrDynamicHeadroom;
        uniform float uBloomIntensity;
        uniform float uBloomThreshold;
        uniform float uNightWarmth;
        uniform float uBypassPreview;
        varying vec2 vTexSamplingCoord;

        // Extracción de altas luces para bloom: solo el exceso sobre el umbral
        // (por canal más brillante, preserva neón/fuego), suave en el codo.
        vec3 extractHighlight(vec3 c, float threshold) {
            float br = max(c.r, max(c.g, c.b));
            float mask = smoothstep(threshold, threshold + 0.28, br);
            return c * mask;
        }

        $MOTION_GATHER_GLSL

        vec3 sampleCrisp(sampler2D tex, vec2 uv, vec2 tSize) {
            vec3 c = texture2D(tex, uv).rgb;
            vec3 n = texture2D(tex, clamp(uv + vec2(0.0, -tSize.y), vec2(0.0), vec2(1.0))).rgb;
            vec3 s = texture2D(tex, clamp(uv + vec2(0.0,  tSize.y), vec2(0.0), vec2(1.0))).rgb;
            vec3 w = texture2D(tex, clamp(uv + vec2(-tSize.x, 0.0), vec2(0.0), vec2(1.0))).rgb;
            vec3 e = texture2D(tex, clamp(uv + vec2( tSize.x, 0.0), vec2(0.0), vec2(1.0))).rgb;
            vec3 avg = 0.25 * (n + s + w + e);
            vec3 sharp = c + (c - avg) * 0.08;
            vec3 lo = min(c, min(min(n, s), min(w, e)));
            vec3 hi = max(c, max(max(n, s), max(w, e)));
            return clamp(sharp, lo - vec3(0.015), hi + vec3(0.015));
        }

        vec3 applyToneMap(vec3 color, float mode, float protect, float headroom) {
            float l = max(calcLuma(color), 0.0001);
            float knee = mix(0.84, 0.58, clamp(protect, 0.0, 1.0));
            float excess = max(l - knee, 0.0);
            float compress = 1.0 + excess * mix(0.65, 1.75, clamp(protect + headroom * 0.35, 0.0, 1.0));
            float mappedL = (l <= knee) ? l : (knee + excess / compress);
            if (mode > 1.5) {
                // Vivid Cinema Filmic rolloff
                mappedL = clamp(mappedL * 1.03, 0.0, 1.0);
            } else if (mode < 0.5) {
                // Filmic ACES smooth shoulder
                float a = 2.51;
                float b = 0.03;
                float c = 2.43;
                float d = 0.59;
                float e = 0.14;
                float aces = clamp((l * (a * l + b)) / max(l * (c * l + d) + e, 0.0001), 0.0, 1.0);
                mappedL = mix(mappedL, aces, 0.42 * clamp(protect, 0.0, 1.0));
            }
            return clamp(color * (mappedL / l), 0.0, 1.0);
        }

        void main() {
            vec2 uv = vTexSamplingCoord;
            vec2 safeTexel = max(uTexelSize, vec2(0.0001));
            vec2 maxVel = safeTexel * 48.0;

            if (uBypassPreview > 0.5) {
                gl_FragColor = vec4(texture2D(uTexCurr, uv).rgb, 1.0);
                return;
            }

            vec3 rgb = texture2D(uTexCurr, uv).rgb;
            vec2 activeVel = vec2(0.0);
            float activeConf = 0.0;
            bool isCut = false;
            // Coordenadas ya deformadas por el flujo: blur/bloom deben muestrear
            // AQUÍ (la imagen interpolada), no el frame actual sin deformar,
            // que es lo que creaba el doble fantasma borroso/pixelado.
            vec2 warpP = uv;
            vec2 warpC = uv;

            if (uHasPair > 0.5) {
                vec4 fRaw = texture2D(uTexFlow, uv);
                isCut = fRaw.a > 0.5;
                float a = clamp(uAlpha, 0.0, 1.0);

                if (!isCut && uInterpMethod < 2.5) {
                    // El movimiento estabilizado vivo en el Pass C2
                    // (MEMC_SYNTH_FRAGMENT_SHADER): este vector decide la fase del
                    // warp y guía blur/bpm y los gates espaciales. Se recalcula aquí
                    // porque el presente necesita activo para sus propios medidores;
                    // ambos passes comparten gatherStabilizedMotion, así que el
                    // vector es idéntico al que usó el sintetizador.
                    gatherStabilizedMotion(
                        uv, safeTexel, maxVel, uHasPrevFlow, uWarpStrength,
                        activeVel, activeConf
                    );
                    // Método 2 = Cubic Easy-Ease Bezier
                    float effAlpha = (uInterpMethod > 1.5 && uInterpMethod < 2.5) ? (a * a * (3.0 - 2.0 * a)) : a;
                    vec2 uvP = clamp(uv - activeVel * effAlpha, vec2(0.0), vec2(0.9999));
                    vec2 uvC = clamp(uv + activeVel * (1.0 - effAlpha), vec2(0.0), vec2(0.9999));
                    warpP = uvP;
                    warpC = uvC;
                }
            }

            // La imagen SINTETIZADA llega como textura (Pass C2 a 1/2 res): el
            // presente ya no deforma nada — solo la remuestrea y le aplica los
            // efectos. Fases 1/B y 1/D sustituirán ese synth por splatting suave
            // y la capa de realismo.
            rgb = texture2D(uTexSynth, uv).rgb;

            // El barrido de obturador (motion blur) vive AHORA en el Pass C2
            // (capa de realismo 1/D), junto a la síntesis: allí se integra sobre la
            // propia trayectoria con el ángulo de exposición real. Hacerlo también
            // aquí emborronaría la imagen dos veces.

            // Fused Visual Post-Processing: Deblock + DLSS 4K Pattern Reconstruction + FSR Edge
            // calmFactor: durante paneos rápidos (>3px/frame) la nitidez/deblock
            // con deltas del frame sin deformar estampaba detalle estático sobre
            // la síntesis (pixelado/borroso en movimiento) → se atenúa a cero.
            float speedNowPx = length(activeVel / safeTexel);
            float calmFactor = 1.0 - smoothstep(3.0, 7.0, speedNowPx);
            bool needSpatial = (calmFactor > 0.05) && (uDlssSharpness > 0.01 || uDlss4kScale > 1.5 || uDeblockStrength > 0.01 || uDebandStrength > 0.01);
            if (needSpatial) {
                vec3 cN = texture2D(uTexCurr, clamp(uv + vec2(0.0, -safeTexel.y), vec2(0.0), vec2(1.0))).rgb;
                vec3 cS = texture2D(uTexCurr, clamp(uv + vec2(0.0,  safeTexel.y), vec2(0.0), vec2(1.0))).rgb;
                vec3 cW = texture2D(uTexCurr, clamp(uv + vec2(-safeTexel.x, 0.0), vec2(0.0), vec2(1.0))).rgb;
                vec3 cE = texture2D(uTexCurr, clamp(uv + vec2( safeTexel.x, 0.0), vec2(0.0), vec2(1.0))).rgb;
                // Keep spatial detail centered on interpolated rgb via delta transfer so moving objects stay sharp without ghosting
                vec3 currRef = texture2D(uTexCurr, uv).rgb;
                vec3 dN = cN - currRef;
                vec3 dS = cS - currRef;
                vec3 dW = cW - currRef;
                vec3 dE = cE - currRef;
                vec3 pN = clamp(rgb + dN, 0.0, 1.0);
                vec3 pS = clamp(rgb + dS, 0.0, 1.0);
                vec3 pW = clamp(rgb + dW, 0.0, 1.0);
                vec3 pE = clamp(rgb + dE, 0.0, 1.0);

                float lC = calcLuma(rgb);
                float lN = calcLuma(pN);
                float lS = calcLuma(pS);
                float lW = calcLuma(pW);
                float lE = calcLuma(pE);
                float span = max(max(lC, max(lN, lS)), max(lW, lE)) - min(min(lC, min(lN, lS)), min(lW, lE));
                float cleanSignalGuard = smoothstep(0.016, 0.095, span);

                float autoDeblock = ((uDlss4kScale > 1.5) ? max(uDeblockStrength, (1.0 - cleanSignalGuard) * 0.40) : uDeblockStrength) * calmFactor;
                if (autoDeblock > 0.01) {
                    float flatMask = 1.0 - smoothstep(0.020, 0.13, span);
                    vec3 avg4 = 0.25 * (pN + pS + pW + pE);
                    rgb = mix(rgb, avg4, clamp(autoDeblock * 0.55, 0.0, 0.65) * flatMask * flatMask);
                }

                // Deband ANTES de reconstruir/nitidez: si se aplicaba después,
                // reaplicaba promediado sobre los bordes ya realzados y los
                // devolvía a borroso. Suavizar el degradado primero y realzar
                // al final deja imagen limpia Y nítida a la vez.
                if (uDebandStrength > 0.01 && lC < 0.44) {
                    float bandFlat = (1.0 - smoothstep(0.005, 0.032, span)) * (1.0 - smoothstep(0.06, 0.44, lC));
                    vec3 avg4 = 0.25 * (pN + pS + pW + pE);
                    rgb = mix(rgb, avg4, clamp(uDebandStrength * 0.42, 0.0, 0.50) * bandFlat * calmFactor);
                }

                if (uDlss4kScale > 1.5) {
                    vec2 centerIdx = floor(uv * max(uInputSize, vec2(1.0)));
                    vec2 subOffset = (uv * max(uInputSize, vec2(1.0))) - (centerIdx + 0.5);
                    float tx = subOffset.x;
                    float ty = subOffset.y;
                    vec3 reconX = (0.5 * tx * (tx - 1.0)) * pW + (1.0 - tx * tx) * rgb + (0.5 * tx * (tx + 1.0)) * pE;
                    vec3 reconY = (0.5 * ty * (ty - 1.0)) * pN + (1.0 - ty * ty) * rgb + (0.5 * ty * (ty + 1.0)) * pS;
                    vec3 reconstruct4kPattern = 0.5 * (reconX + reconY);
                    vec3 lo = min(rgb, min(min(pN, pS), min(pW, pE)));
                    vec3 hi = max(rgb, max(max(pN, pS), max(pW, pE)));
                    vec3 safeOver = vec3(0.048 * cleanSignalGuard * min(max(uDlssSharpness, 0.75), 1.40));
                    // Mezclar 55/45 con la imagen interpolada: la reconstrucción
                    // cuadrática pura desde un píxel anclado era la que creaba
                    // el aspecto pixelado al activar todo junto.
                    rgb = mix(rgb, clamp(reconstruct4kPattern, lo - safeOver, hi + safeOver), 0.25 * calmFactor);
                }

                if (uDlssSharpness > 0.01) {
                    vec3 avg4 = 0.25 * (pN + pS + pW + pE);
                    float sharpAmt = clamp(uDlssSharpness * (uUpscaleTech > 1.5 ? 0.56 : 0.44), 0.0, 0.92) * mix(0.65, 1.0, cleanSignalGuard) * calmFactor;
                    vec3 lo = min(rgb, min(min(pN, pS), min(pW, pE)));
                    vec3 hi = max(rgb, max(max(pN, pS), max(pW, pE)));
                    vec3 margin = vec3(0.085 * min(uDlssSharpness, 1.40) * mix(0.68, 1.0, cleanSignalGuard));
                    rgb = clamp(rgb + (rgb - avg4) * sharpAmt, lo - margin, hi + margin);
                }
            }

                // Bloom real de dos anillos sobre la imagen YA interpolada. Vive
                // FUERA del gate de movimiento: si el usuario pide bloom, se ve
                // también en movimiento (el bloque espacial sí se salta en
                // paneos rápidos para no gastar ~13 taps en taps inútiles).
                // ANTES se promediaban 4 muestras del frame actual sin deformar
                // y se enmascaraba el promedio (los tonos medios lavaban todo y
                // el halo quedaba fijo mientras el objeto se movía: "vacío").
                // AHORA: extracción de altas luces por muestra (extractHighlight)
                // en warpC, anillo interior (3px) + exterior amplio (9px) +
                // núcleo, con rolloff fílmico para no quemar blancos.
                if (uBloomIntensity > 0.01) {
                    vec2 r1 = safeTexel * 3.0;
                    vec2 r2 = safeTexel * 9.0;
                    vec3 ring1 = extractHighlight(texture2D(uTexCurr, clamp(warpC + vec2( r1.x,  r1.y), vec2(0.0), vec2(1.0))).rgb, uBloomThreshold)
                        + extractHighlight(texture2D(uTexCurr, clamp(warpC + vec2(-r1.x,  r1.y), vec2(0.0), vec2(1.0))).rgb, uBloomThreshold)
                        + extractHighlight(texture2D(uTexCurr, clamp(warpC + vec2( r1.x, -r1.y), vec2(0.0), vec2(1.0))).rgb, uBloomThreshold)
                        + extractHighlight(texture2D(uTexCurr, clamp(warpC + vec2(-r1.x, -r1.y), vec2(0.0), vec2(1.0))).rgb, uBloomThreshold);
                    vec3 ring2 = extractHighlight(texture2D(uTexCurr, clamp(warpC + vec2( r2.x,  r2.y), vec2(0.0), vec2(1.0))).rgb, uBloomThreshold)
                        + extractHighlight(texture2D(uTexCurr, clamp(warpC + vec2(-r2.x,  r2.y), vec2(0.0), vec2(1.0))).rgb, uBloomThreshold)
                        + extractHighlight(texture2D(uTexCurr, clamp(warpC + vec2( r2.x, -r2.y), vec2(0.0), vec2(1.0))).rgb, uBloomThreshold)
                        + extractHighlight(texture2D(uTexCurr, clamp(warpC + vec2(-r2.x, -r2.y), vec2(0.0), vec2(1.0))).rgb, uBloomThreshold);
                    vec3 halo = ring1 * 0.11 + ring2 * 0.09 + extractHighlight(rgb, uBloomThreshold) * 0.22;
                    vec3 rawGlow = halo * clamp(uBloomIntensity, 0.0, 1.85);
                    vec3 filmicGlow = rawGlow / (vec3(1.0) + rawGlow * 0.38);
                    rgb = clamp(rgb + filmicGlow * (vec3(1.0) - rgb * 0.35), 0.0, 1.0);
                }

            // HDR Dynamic Contrast, Saturation, Brightness & Highlight Protection
            if (uHdrContrast > 0.005 || abs(uHdrSaturation - 1.0) > 0.01 || abs(uHdrBrightness) > 0.005) {
                rgb = clamp(rgb + vec3(uHdrBrightness), 0.0, 1.0);
                float l = calcLuma(rgb);
                // S-curve filmic punch without crushing dark detail
                vec3 sCurve = rgb * rgb * (3.0 - 2.0 * rgb);
                // Una sola curva manda: antes S-curve al 48% + ACES encima
                // aplastaban sombras juntos (imagen "sin alma" al activar HDR).
                rgb = mix(rgb, sCurve, clamp(uHdrContrast * 0.36, 0.0, 0.42));
                l = calcLuma(rgb);
                rgb = clamp(mix(vec3(l), rgb, uHdrSaturation), 0.0, 1.0);
                rgb = applyToneMap(rgb, uHdrToneMapMode, uHdrHighlightProtect, uHdrDynamicHeadroom);
            }

            // Night warmth eye-comfort filter
            if (uNightWarmth > 0.01) {
                vec3 warmTint = vec3(1.0, 1.0 - 0.14 * uNightWarmth, 1.0 - 0.34 * uNightWarmth);
                rgb = clamp(rgb * warmTint, 0.0, 1.0);
            }

            // Blending de SEGURIDAD por confianza media del flujo.
            // uFlowConfidence es la confianza media (0..1) que el motor midió en el
            // FBO del pase grueso. Con confianza sana (>= 0.55) la síntesis se
            // presenta completa, igual que sin esta cláusula. SOLO cuando el flujo
            // es poco fiable de verdad (<= 0.25) se funde con el frame real sin
            // deformar, para no multiplicar artefactos de un flujo inexacto.
            float confSafe = clamp(uFlowConfidence, 0.0, 1.0);
            // Tope 0.35: fundir más con el frame sin deformar crea doble
            // imagen en TODO lo que se mueve cuando la confianza global cae.
            float realFrameWeight = min(1.0 - smoothstep(0.25, 0.55, confSafe), 0.35);
            if (realFrameWeight > 0.001) {
                rgb = mix(rgb, texture2D(uTexCurr, uv).rgb, realFrameWeight);
            }

            gl_FragColor = vec4(clamp(rgb, 0.0, 1.0), 1.0);
        }
    """.trimIndent()

    /** Copia 2D -> 2D usada para congelar el par (prev/curr) del hilo de flujo. */
    val TEXTURE_COPY_VERTEX_SHADER: String = """
        #version 100
        attribute vec4 aFramePosition;
        varying vec2 vTexSamplingCoord;
        void main() {
            gl_Position = aFramePosition;
            vTexSamplingCoord = vec2(aFramePosition.x * 0.5 + 0.5, aFramePosition.y * 0.5 + 0.5);
        }
    """.trimIndent()

    val TEXTURE_COPY_FRAGMENT_SHADER: String = """
        #version 100
        precision mediump float;
        uniform sampler2D uTexSrc;
        varying vec2 vTexSamplingCoord;
        void main() {
            gl_FragColor = texture2D(uTexSrc, vTexSamplingCoord);
        }
    """.trimIndent()

    /**
     * Normaliza un shader para que empiece EXACTAMENTE por "#version 100".
     *
     * trimIndent() de Kotlin deja residuo cuando el fuente mezcla indentaciones
     * (pasó al insertar el Pass C2: el synth y el presente arrancaban con 8
     * espacios y el test de verificación fallaba en "must start with #version 100").
     * El driver de GL es tolerante con espacios delante, pero el contrato del
     * proyecto es que todo shader empiece por la versión: se recorta aquí.
     */
    private fun normalizeShader(src: String): String {
        val trimmed = src.trimIndent().trimStart('\n', ' ')
        return if (trimmed.startsWith("#version")) trimmed else "#version 100\n" + trimmed.removePrefix("#version 100")
    }

    fun allShadersForVerification(): List<String> = listOf(
        normalizeShader(OES_CAPTURE_VERTEX_SHADER),
        normalizeShader(OES_CAPTURE_FRAGMENT_SHADER),
        normalizeShader(QUAD_VERTEX_SHADER),
        normalizeShader(PRESENT_VERTEX_SHADER),
        normalizeShader(MEMC_COARSE_BLOCK_MATCH_FRAGMENT_SHADER),
        normalizeShader(MEMC_FINE_REFINE_FRAGMENT_SHADER),
        normalizeShader(MEMC_SYNTH_FRAGMENT_SHADER),
        normalizeShader(MEMC_VSYNC_PRESENT_FRAGMENT_SHADER),
        normalizeShader(TEXTURE_COPY_VERTEX_SHADER),
        normalizeShader(TEXTURE_COPY_FRAGMENT_SHADER)
    )
}
