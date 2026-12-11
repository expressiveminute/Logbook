package com.highfly.logbook.worldglobe

/**
 * GLSL-Quellen für die Preview-Kugel ([WorldGlobePreviewRenderer]).
 *
 * Texturiertes Programm: Lambert-Beleuchtung im Welt-Raum (die Kugel ist
 * Radius 1 und das Modell eine reine Drehung, die Normale ist also die
 * gedrehte Position - bewusst NICHT uModelView, denn die View-Matrix enthält
 * die Kamera-Translation und würde die Normale verfälschen) und ein
 * weichgezeichneter Kugelrand über den Blickwinkel zur Normale - ohne MSAA
 * wäre die Silhouette sonst eine harte Treppenkante. Der Fragment-Shader
 * schreibt premultiplied Alpha, damit die transluzente Surface sauber mit dem
 * Dashboard-Hintergrund mischt.
 *
 * Flaches Programm für die Overlay-Geometrie (Routen als GL_LINES,
 * Flughäfen als GL_POINTS): einfarbig, ohne Textur.
 */
object WorldGlobeShaders {

    const val TEXTURED_VERTEX = """
uniform mat4 uMvp;
uniform mat4 uModel;
attribute vec4 aPos;
attribute vec2 aTex;
varying vec2 vTex;
varying vec3 vNormal;
void main() {
    vTex = aTex;
    // uModel ist eine reine Drehung: die gedrehte Position ist die Normale.
    vNormal = (uModel * aPos).xyz;
    gl_Position = uMvp * aPos;
}
"""

    const val TEXTURED_FRAGMENT = """
precision mediump float;
uniform sampler2D uSampler;
uniform vec3 uTint;
uniform vec3 uLight;
uniform float uAmbient;
varying vec2 vTex;
varying vec3 vNormal;
void main() {
    vec3 tex = texture2D(uSampler, vTex).rgb;
    vec3 n = normalize(vNormal);
    float diff = max(dot(n, normalize(uLight)), 0.0);
    vec3 rgb = tex * uTint * (uAmbient + (1.0 - uAmbient) * diff);
    // Weicher Rand ohne MSAA: an der Silhouette geht der Blickwinkel gegen 0.
    float rim = dot(n, vec3(0.0, 0.0, 1.0));
    float alpha = smoothstep(0.0, 0.05, rim);
    gl_FragColor = vec4(rgb * alpha, alpha);
}
"""

    const val FLAT_VERTEX = """
uniform mat4 uMvp;
uniform float uPointSize;
attribute vec4 aPos;
void main() {
    gl_Position = uMvp * aPos;
    gl_PointSize = uPointSize;
}
"""

    const val FLAT_FRAGMENT = """
precision mediump float;
uniform vec4 uColor;
void main() {
    gl_FragColor = uColor;
}
"""
}
