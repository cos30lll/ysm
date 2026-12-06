"""Original cherry petal pixels, dedicated to the public domain under CC0-1.0.

The twelve views are individually hand-drawn. A dot is transparent. The
palette moves from warm highlights to the pink shadow along a folded edge.
"""

from PIL import Image

palette = {
    ".": (0, 0, 0, 0),
    "H": (255, 238, 215, 255),
    "L": (255, 201, 187, 255),
    "P": (238, 149, 165, 255),
    "S": (188, 101, 139, 255),
    "D": (133, 75, 111, 255),
}

petals = (
    # Broad front view with a cleft at the tip.
    ("........", ".HL..LP.", ".HLLLPP.", ".LLLPSP.", "..LLPS..", "...PS...", "...S....", "........"),
    # A lifted lip, rolling toward the right.
    ("........", "...LHL..", "..LLHPL.", "..PPPLL.", "...PSSL.", "....PS..", ".....D..", "........"),
    # A petal tipping over sideways.
    ("........", "........", ".HHLL...", "..HLPLP.", ".LLPPSS.", "..PSS...", "........", "........"),
    # Cupped diagonally, with the darker underside exposed.
    ("........", "....HP..", "...LLS..", "..LLPSP.", "..PPSS..", "..PSD...", ".P......", "........"),
    # A slender edge twisting away.
    ("........", "..HL....", "...LP...", "...LP...", "....PS..", ".....S..", "......D.", "........"),
    # A notched side profile lit along the lower lobe.
    ("........", ".....P..", "...LPS..", ".HLLP...", ".LLPPPS.", "..PSSP..", "........", "........"),
    # Raised shoulders folding along a central vein.
    ("........", "..HL.P..", ".HHLPPL.", ".LLPSPL.", "..LPSP..", "...PS...", "....S...", "........"),
    # The light catches the inside of a curled petal.
    ("........", "...PS...", "..PSPL..", ".PSSLHL.", "..SPLLP.", "...PLP..", "....P...", "........"),
    # Slanted narrow face, viewed along the fold.
    ("........", "......H.", ".....HL.", "....LLP.", "..LPPS..", ".PSS....", "........", "........"),
    # Wide, almost horizontal, with a scalloped end.
    ("........", "........", "....HL..", "..LLHLP.", ".PPPP...", "..SPPLL.", "....PP..", "........"),
    # Rounded lobe tipping down toward the stem.
    ("........", "..P.HL..", "..PLHLP.", "..PSLLP.", "...SPL..", "...DSP..", "....S...", "........"),
    # Reverse of a petal, with a small warm rim.
    ("........", ".....L..", "....PHL.", "...PSLP.", "..PSPP..", "..SDP...", "..S.....", "........"),
)


def originalPetalAtlas():
    edge = len(petals[0])
    atlas = Image.new("RGBA", (edge * len(petals), edge))
    for index, rows in enumerate(petals):
        if len(rows) != edge or any(len(row) != edge for row in rows):
            raise ValueError(f"Invalid petal grid at index {index}")
        tile = Image.new("RGBA", (edge, edge))
        tile.putdata([palette[pixel] for row in rows for pixel in row])
        atlas.paste(tile, (index * edge, 0))
    return atlas
