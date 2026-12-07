Synthetic 440 Hz mono tone, 48 kHz, 0.25 seconds. No copyrighted recording.

Generated locally with:
ffmpeg -f lavfi -i sine=frequency=440:sample_rate=48000 -t 0.25 -ac 1 -c:a libopus -b:a 32k tone-opus.webm
ffmpeg -i tone-opus.webm -map 0:a:0 -c:a copy -f ogg tone-opus.ogg
ffmpeg -f lavfi -i color=c=black:s=160x90:r=10 -f lavfi -i sine=frequency=440:sample_rate=48000 -t 0.3 -c:v mpeg4 -q:v 10 -ac 1 -c:a aac -b:a 48k -shortest tone-muxed.mp4

The instrumented remux test feeds the real WebM fixture through the app bundled
FFmpegKit and checks its Ogg output in MediaStore, MediaExtractor and MediaPlayer.
The muxed MP4 fixture contains a black video track and a 440 Hz AAC audio track.
Its test checks that the real download remux publishes playable M4A with only audio.
