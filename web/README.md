# Web demo

A landing page with an acted call to Amma or Nani. There is no sign-in, server or key: it is plain HTML, CSS and JavaScript with recorded clips.

- `calls.json` and `tapes.json` hold every line. After changing one, delete its clip in `voice/` and run `python web/voices.py --check`, which makes the clip with a Sarvam stock voice and hears it back with Saaras.
- Try it: `python -m http.server 4173 --directory web`, then open http://localhost:4173
- Deploy it: `npx vercel deploy web --prod`
