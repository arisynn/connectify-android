#!/usr/bin/env python3
"""Prepare Connectify native's one shared tile palette and offline, nonverbal SFX.

Run from any directory with Python 3.9+; no external tools or network required.
Images are unmodified game art from this repository's premium fruit catalog
(public/art/premium/fruit/). Keep their original ownership and licensing.
Audio cues are synthesized here, without external sound samples.
"""
from pathlib import Path
from math import pi, sin, cos, exp
from random import Random
from struct import pack
import wave
import shutil

ROOT = Path(__file__).resolve().parents[1]
ART = ROOT / "public/art/premium/fruit"
OUT = ROOT / "native-app/src/main/assets"
RATE = 32000
# Shared color IDs: strawberry, banana, blueberry, avocado, grapes, pineapple.
TILES = [0, 9, 4, 5, 10, 7]


def render(name, duration, peak, notes, air=None):
    """Each note: start, frequency, gain, decay, initial pitch bend (Hz)."""
    samples = [0.0] * int(duration * RATE)
    for start, hz, amp, decay, bend in notes:
        offset = round(RATE * start)
        for i in range(offset, len(samples)):
            t = (i - offset) / RATE
            phase = 2 * pi * (hz*t + bend*.019*(1-exp(-t/.019)))
            env = min(t/.0025, 1.0) * exp(-t / decay)
            body = sin(phase) + .19*sin(2*phase)*exp(-t/.05)
            body += .13*sin(3.02*phase)*exp(-t/.014)
            samples[i] += amp * env * body
    if air:
        start, gain, length = air
        rng = Random(423)
        smoothed = 0.0
        for i in range(int(RATE*length)):
            t = i/(RATE*length)
            smoothed = .8*smoothed + .2 * rng.uniform(-1,1)
            samples[int(start*RATE) + i] += gain*smoothed*(1 - cos(2*pi*t))*.5
    for i in range(1, min(int(.012*RATE),len(samples))):
        samples[-i] *= .5-.5*cos(pi * (i-1)/(.012*RATE))
    scale = peak * 32767 / max(map(abs, samples))
    pcm = [round(s*scale) for s in samples]
    assert 500 < max(map(abs, pcm)) < 16000 and pcm[0] == pcm[-1] == 0
    with wave.open(str(OUT / "sfx" / (name + ".wav")), "wb") as sound:
        sound.setparams((1, 2, RATE, len(pcm), "NONE", "not compressed"))
        sound.writeframes(pack("<%dh" % len(pcm), *pcm))


def main():
    for sub in ("tile", "sfx"):
        (OUT / sub).mkdir(parents=True, exist_ok=True)
    for i, original in enumerate(TILES):
        shutil.copyfile(ART / f"{original}.webp", OUT / "tile" / f"{i}.webp")
    # Soft contact, denials, and change-of-direction sounds stay below cascade peaks.
    render("select", .098, .22, [(0, 698, 1, .022, -170), (.007, 1397, .21, .022, 0)])
    render("invalid", .172, .21, [(0, 295, 1, .024, 90), (.068, 221, .88, .024, 42)])
    render("swap", .125, .18, [(0, 390, 1, .021, -156), (.039, 570, .64, .016, -122)],
           (.002, .49, .094))
    render("fall", .09, .15, [(0, 238, 1, .015, 145), (.021, 334, .42, .014, 76)])
    # Stable tonal center underneath the SoundPool combo pitch ladder.
    render("link", .237, .34, [(0, 523.25, 1, .047, -122), (.041, 784, .75, .05, -140),
                               (.049, 1568, .16, .03, 0)])
    render("clear", .193, .35, [(0, 523.25, 1, .04, -180), (.012, 1046.5, .36, .044, -220),
                                 (.023, 784, .45, .036, -85)])
    render("special", .31, .38, [(0, 261.63, 1, .07, 200), (.028, 523.25, .92, .058, -124),
                                  (.054, 784, .66, .061, -94), (.081, 1046.5, .52, .06, 0)],
           (.004, .68, .14))
    render("shuffle", .32, .24, [(i*.039, hz, 1, .021, -100)
                                  for i, hz in enumerate((392, 523, 659, 880, 784, 659))],
           (.0, 1.0, .265))
    render("hint", .246, .22, [(0, 784, 1, .039, 0), (.079, 1046.5, .71, .041, 0)])
    render("win", .718, .39, [(i*.079, hz, 1, .094, -18)
                               for i, hz in enumerate((523.25, 659.25, 784, 1046.5))] +
           [(.237, 523.25, .46, .115, 0), (.239, 784, .4, .11, 0)])
    render("lose", .425, .26, [(0, 440, 1, .066, 0), (.094, 392, .8, .06, 0),
                                (.179, 329.63, .81, .067, 0)])


if __name__ == "__main__":
    main()
