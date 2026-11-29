Synthetic F35 test media, generated locally with FFmpeg h264_videotoolbox software encoding.
No external media or user content. 96x64 testsrc, 10 fps, 4 seconds, 440 Hz sine AAC audio.

Command: `ffmpeg -f lavfi -i testsrc=size=96x64:rate=10:duration=4 -f lavfi -i sine=frequency=440:duration=4 -c:v h264_videotoolbox -allow_sw 1 -pix_fmt yuv420p -c:a aac -movflags +faststart -shortest original.mp4`

Original SHA-256: `97c327fc3ee77a087ef4debd0dd757ee3e7184738b311bb39aef286553e48c4d`
Size: 57159 bytes. Declared duration: 4000 ms. This fixture verifies container metadata and byte preservation; actual browser playback is separate runtime evidence.
