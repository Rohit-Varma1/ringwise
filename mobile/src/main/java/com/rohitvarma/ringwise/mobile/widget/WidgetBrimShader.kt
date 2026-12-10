package com.rohitvarma.ringwise.mobile.widget

/**
 * Brim's drawing, word for word from the draft Rohit approved on 2026-11-21 (brim.html and common.js): the same program the draft page runs in the browser, run here on the phone's own
 * graphics chip. Do not edit it to "improve" the look: the widget is promised to move exactly as that draft.
 *
 * The bubbles' places are the one thing taken out of the program: the draft works them out with a formula
 * (`hash11`) whose answer depends on the graphics chip (the Mac's chip is up to 0.43 away from exact arithmetic),
 * so each phone would put its bubbles somewhere else. [BUBBLES] holds the answers of the chip the draft's pictures
 * were captured on, read from it to 1 part in 16 million, and the program takes them as `uB`.
 *
 * Two more things differ from the draft page, both outside its drawing of the glass and liquid: the card's own rim can
 * be switched off (uRim 0), because the widget's glass has its own, and the card's dark tint left out (uSee 0)
 * for the same reason ([WidgetBrim.Scene]).
 */
internal object WidgetBrimShader {
    const val VERTEX = "attribute vec2 a;void main(){gl_Position=vec4(a,0.,1.);}"

    /** The draft page's own preamble (common.js, fsHead), plus the rim's switch. */
    const val HEAD = """precision highp float;
uniform vec2 iRes; uniform float iTime; uniform float uPh; uniform float uDp; uniform vec3 uCol; uniform float uDeep; uniform float uClose; uniform float uPace;
uniform sampler2D uMask; uniform vec2 uTilt; uniform vec3 uTouch; uniform float uSee;
#define half4 vec4
#define half3 vec3
#define float2 vec2
#define float3 vec3
#define float4 vec4
vec4 maskAt(vec2 p){ return texture2D(uMask, p / iRes); }
uniform float uRim;
uniform vec4 uB[14];
"""

    /**
     * For each of the 14 bubbles: where across the card it rises, how many times a loop (as the draft's formula turns
     * it into 1 to 3), where in its rise it starts, and how big it is. The draft's `hash11` of the bubble's number
     * plus 1, 9, 5 and 3, as the Mac's graphics chip answers.
     */
    val BUBBLES = floatArrayOf(
        0.3203125f, 0.2324219f, 0.5156250f, 0.9335937f,
        0.9384766f, 0.0273438f, 0.2832031f, 0.6640625f,
        0.9335937f, 0.8007812f, 0.9492187f, 0.5156250f,
        0.6640625f, 0.4335938f, 0.9492187f, 0.2832031f,
        0.5156250f, 0.2700195f, 0.2324219f, 0.9492187f,
        0.2832031f, 0.0820313f, 0.0273438f, 0.9492187f,
        0.9492187f, 0.9375000f, 0.8007812f, 0.2324219f,
        0.9492187f, 0.0390625f, 0.4335938f, 0.0273438f,
        0.2324219f, 0.8925781f, 0.2700195f, 0.8007812f,
        0.0273438f, 0.3496094f, 0.0820313f, 0.4335938f,
        0.8007812f, 0.1054688f, 0.9375000f, 0.2700195f,
        0.4335938f, 0.7558594f, 0.0390625f, 0.0820313f,
        0.2700195f, 0.2851563f, 0.8925781f, 0.9375000f,
        0.0820313f, 0.2255859f, 0.3496094f, 0.0390625f,
    )

    /** brim.html's `frag`, unchanged but for `uB` in place of the bubbles' four `hash11` calls and `* uRim` on the card rim's two terms. */
    const val BODY = """
float hash11(float x){ return fract(sin(x * 127.1) * 43758.5453); }
float sdBox(vec2 p, vec2 b, float r){ vec2 q = abs(p) - b + r; return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r; }
const float TAU = 6.2831853;

vec4 shade(vec2 p){
  vec2 q = p / uDp; vec2 size = iRes / uDp;
  vec4 m = maskAt(p);
  float live = mix(0.55, 1.5, uClose);
  // the glass: its outside is the digit's edge, its hollow starts a wall's thickness in
  float glass = m.r;
  float hollow = smoothstep(0.66, 0.80, m.g) * glass;
  float wall = glass - hollow;
  // one level through every digit: nearly empty five hours out, to the brim when due
  float top = 60.0, bottom = 150.0;
  float level = mix(bottom - 7.0, top + 4.0, uClose);
  float surf = level + (1.5 * sin(q.x * 0.055 + uPh) + 0.8 * sin(q.x * 0.12 - 2.0 * uPh)) * live;
  float under = smoothstep(surf - 0.6, surf + 0.6, q.y);
  float liquid = hollow * under;

  // slope of the glass, for its highlights
  vec2 g = vec2(maskAt((q + vec2(1.0, 0.0)) * uDp).g - maskAt((q - vec2(1.0, 0.0)) * uDp).g,
                maskAt((q + vec2(0.0, 1.0)) * uDp).g - maskAt((q - vec2(0.0, 1.0)) * uDp).g);
  float leftLit = clamp(g.x * 4.0, 0.0, 1.0);
  float rightLit = clamp(-g.x * 4.0, 0.0, 1.0);
  float topLit = clamp(g.y * 4.0, 0.0, 1.0);

  // the liquid: lit from inside, brightest just under the surface, deep colour lower down
  // a dark colour picked by hand (uDeep on): the light under the surface is a thin band, so even a shallow pool's
  // body is that colour (2026-11-29: at 48 dp deep the light was the whole pool four hours out, and it read pale)
  // (the draft's own lines are kept word for word for every other colour, so those pictures stay the same bytes)
  float depth = clamp((q.y - surf) / 48.0, 0.0, 1.0);
  vec3 liq = mix(mix(uCol, vec3(1.0), 0.22) * 1.12, uCol * uCol * 0.62 + uCol * 0.06, smoothstep(0.0, 1.0, depth));
  float swell = 0.10;
  if (uDeep > 0.001) {
    depth = clamp((q.y - surf) / 7.0, 0.0, 1.0);
    liq = mix(mix(uCol, vec3(1.0), 0.12) * 1.12, max(uCol * uCol * 0.62 + uCol * 0.06, uCol * uDeep), smoothstep(0.0, 1.0, depth));
    swell = 0.04;
  }
  liq += vec3(1.0) * exp(-pow((q.y - surf - 1.2) / 1.6, 2.0)) * 0.75;                     // the bright skin of the surface
  liq *= 0.62 + 0.38 * smoothstep(0.66, 0.99, m.g);                                         // thicker glass at the sides: a little darker there
  liq += mix(uCol, vec3(1.0), 0.6) * swell * sin(q.y * 0.07 + q.x * 0.03 - uPh);              // a slow swell of light
  // bubbles: each rises from the bottom to the surface a whole number of times per loop
  float bub = 0.0;
  for (int i = 0; i < 14; i++) {
    float fi = float(i);
    float x = 16.0 + uB[i].x * (size.x - 32.0);
    float trips = 1.0 + floor(uB[i].y * 2.99);
    float u = fract(uPh / TAU * trips + uB[i].z);
    float y = mix(bottom - 4.0, surf + 2.0, u);
    float r = 1.1 + 1.5 * uB[i].w;
    float d = length(q - vec2(x + 1.5 * sin(u * 9.0 + fi), y));
    bub = max(bub, smoothstep(r + 0.5, r - 0.2, d) * smoothstep(0.0, 0.08, u) * smoothstep(1.0, 0.9, u)
              * (0.35 + 0.65 * smoothstep(r * 0.2, r, d)));
  }
  liq = mix(liq, vec3(1.0), bub * 0.6);

  // empty glass above the liquid: barely there, a cool sheen
  vec3 empty = vec3(0.55, 0.62, 0.70) * (0.10 + 0.10 * leftLit);
  float emptyA = 0.16 + 0.10 * leftLit;

  // the wall: clear glass edge-on, bright on the lit side, and it carries the liquid's colour where it holds it
  float sweep = pow(0.5 + 0.5 * cos((q.y * 0.02 + q.x * 0.008) * TAU - uPh), 10.0);
  vec3 wallC = vec3(0.80, 0.86, 0.92) * (0.20 + 0.75 * leftLit + 0.30 * topLit + 0.12 * rightLit) + vec3(1.0) * sweep * leftLit * 0.7;
  wallC = mix(wallC, wallC * 0.55 + mix(uCol, vec3(1.0), 0.2) * 0.75, under);
  float wallA = 0.50 + 0.45 * max(leftLit, topLit) + 0.35 * under;

  float A = uSee;
  vec3 rgb = vec3(0.012, 0.015, 0.024) * A;
  // glow the liquid throws on the card, around the part that is full
  float halo = m.b * (1.0 - glass) * smoothstep(surf - 16.0, surf + 10.0, q.y);
  rgb += uCol * halo * 0.8; A += halo * 0.35;
  // a soft shadow from the glass
  float sh = maskAt((q - vec2(2.0, 3.5)) * uDp).g * (1.0 - glass);
  rgb *= 1.0 - 0.45 * sh;

  float streak = smoothstep(0.80, 0.90, m.g) * smoothstep(0.985, 0.93, m.g) * clamp(g.x * 9.0 + 0.15, 0.0, 1.0);
  liq += vec3(1.0) * streak * 0.22; empty += vec3(1.0) * streak * 0.10;
  vec3 body = mix(empty, liq, under);
  float bodyA = mix(emptyA, 1.0, under);
  rgb = mix(rgb, body, hollow * bodyA); A = mix(A, 1.0, hollow * bodyA);
  rgb = mix(rgb, wallC, wall * clamp(wallA, 0.0, 1.0)); A = mix(A, 1.0, wall * clamp(wallA, 0.0, 1.0));

  float eb = sdBox(q - size * 0.5, size * 0.5, 24.0);
  float rim = smoothstep(1.3, 0.3, abs(eb + 0.7));
  rgb += mix(vec3(1.0), uCol, 0.5) * rim * 0.18 * uRim; A += rim * 0.2 * uRim;
  return vec4(rgb, clamp(A, 0.0, 1.0));
}"""

    /**
     * As the draft page's fsTail, then one more step: the picture leaves here to be stored as an ordinary
     * picture, where a colour can never be brighter than its own cover (alpha), so a glow that is brighter than
     * its cover gets that much cover. With the draft's own dark card under it this never happened.
     */
    const val TAIL = """
void main(){ vec2 p = vec2(gl_FragCoord.x, iRes.y - gl_FragCoord.y); vec4 c = shade(p); c = clamp(c, 0.0, 1.0); c.a = max(c.a, max(c.r, max(c.g, c.b))); gl_FragColor = c; }"""
}
