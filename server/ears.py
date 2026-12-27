"""Hears whether the other person is talking right now, from the sound itself. Captions come too late to take turns by."""
import audioop

FRAME = 160  # 20 ms of 8 kHz mu-law
GAP = 0.25  # a shorter silence than this is inside a word or between two


class Ear:
    def __init__(self):
        self.loud = 0.0  # how loud they usually are
        self.quiet = 999.0  # seconds since they last made a sound
        self.burst = 0.0  # seconds they have been talking without a real gap
        self._on = 0  # loud frames in a row, so a click is not a word
        self._rest = b""

    def feed(self, sound: bytes, over_her: bool = False) -> None:
        """[over_her]: Maya is talking, so faint sound may be her own voice coming back from their phone."""
        self._rest += sound
        while len(self._rest) >= FRAME:
            frame, self._rest = self._rest[:FRAME], self._rest[FRAME:]
            level = audioop.rms(audioop.ulaw2lin(frame, 2), 2)
            if level > (max(500, self.loud * 0.3) if over_her else max(200, self.loud * 0.07)):
                self._on += 1
                if self._on >= 3:
                    self.burst += 0.06 if self._on == 3 else 0.02
                    self.quiet = 0.0
                if not over_her:
                    self.loud += (level - self.loud) * (0.2 if level > self.loud else 0.005)
            else:
                self._on = 0
                self.quiet += 0.02
                if self.quiet > GAP:
                    self.burst = 0.0
