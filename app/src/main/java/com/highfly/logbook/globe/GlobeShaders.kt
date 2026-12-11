package com.highfly.logbook.globe

/**
 * GLSL-Quellen für die Preview-Kugel ([GlobeRenderer]).
 *
 * Vertex-Shader rechnet die Normale im View-Space (Kugel Radius 1, Modellmatrix
 * ist reine Rotation - die Normale ist also die gedrehte Position). Fragment-Shader
 * macht Lambert-Beleuchtung und weichgezeichneten Kugelrand: Ohne MSAA wäre die
 * Silhouette sonst eine harte Treppenkante; über `facing` (dot(Normal, Blickrichtung))
 * wird der Rand im Shader weich nach alpha = 0 gezogen.
 */
object GlobeShaders {

    const val VERTEX = """
uniform mat4 uMvp;
uniform mat4 uModelView;
attribute vec4 aPosition;
attribute vec2 aUv;
varying vec2 vUv;
varying vec3 vNormal;
void main() {
    vUv = aUv;
    vNormal = normalize((uModelView * aPosition).xyz);
    gl_Position = uMvp * aPosition;
}
"""

    const val FRAGMENT = """
precision mediump float;
uniform sampler2D uTexture;
uniform vec3 uTint;
uniform vec3 uLightDir;
uniform float uAmbient;
varying vec2 vUv;
varying vec3 vNormal;
void main() {
    vec4 tex = texture2D(uTexture, vUv);
    vec3 n = normalize(vNormal);
    float diff = max(dot(n, normalize(uLightDir)), 0.0);
    vec3 color = tex.rgb * uTint * (uAmbient + (1.0 - uAmbient) * diff);
    // Weicher Rand ohne MSAA: an der Silhouette geht facing gegen 0.
    float facing = dot(n, vec3(0.0, 0.0, -1.0));
    float alpha = smoothstep(0.0, 0.04, facing);
    // Premultiplied Alpha: so blendet die transluzente Surface sauber mit dem
    // Hintergrund (Dashboard samt Flugzeugen), ohne dunklen Saum am Rand.
    gl_FragColor = vec4(color * alpha, alpha);
}
"""

    /**
     * Flaches Programm für Flugrouten (GL_LINES) und Flughafen-Punkte (GL_POINTS)
     * über der Kugel: einfarbig, ohne Textur. uPointSize wird nur für Punkte genutzt.
     */
    const val FLAT_VERTEX = """
uniform mat4 uMvp;
uniform float uPointSize;
attribute vec4 aPosition;
void main() {
    gl_Position = uMvp * aPosition;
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
