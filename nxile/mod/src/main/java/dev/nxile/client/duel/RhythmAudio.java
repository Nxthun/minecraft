package dev.nxile.client.duel;

import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundSource;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.AL11;
import org.lwjgl.stb.STBVorbis;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.libc.LibCStdlib;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;

/**
 * The duel's song, played on its own OpenAL source in Minecraft's sound context, so the song clock is the playback
 * position itself (not a timer that drifts). Decoding (stb_vorbis) runs off the render thread; AL calls on it.
 * Volume: master x jukebox ("Records") slider.
 */
final class RhythmAudio {
    private ShortBuffer pcm;
    private int channels, rate, buffer, source;
    private boolean started;

    /** Decodes the .ogg (any thread). Throws on a bad file. */
    static RhythmAudio decode(byte[] ogg) {
        ByteBuffer in = MemoryUtil.memAlloc(ogg.length);
        try {
            in.put(ogg).flip();
            try (MemoryStack st = MemoryStack.stackPush()) {
                IntBuffer ch = st.mallocInt(1), sr = st.mallocInt(1);
                ShortBuffer pcm = STBVorbis.stb_vorbis_decode_memory(in, ch, sr);
                if (pcm == null) throw new IllegalStateException("not an ogg vorbis file");
                RhythmAudio a = new RhythmAudio();
                a.pcm = pcm;
                a.channels = ch.get(0);
                a.rate = sr.get(0);
                return a;
            }
        } finally {
            MemoryUtil.memFree(in);
        }
    }

    /** Uploads to OpenAL (render thread). */
    void upload() {
        buffer = AL10.alGenBuffers();
        AL10.alBufferData(buffer, channels == 1 ? AL10.AL_FORMAT_MONO16 : AL10.AL_FORMAT_STEREO16, pcm, rate);
        LibCStdlib.free(pcm);
        pcm = null;
        source = AL10.alGenSources();
        AL10.alSourcei(source, AL10.AL_BUFFER, buffer);
        AL10.alSourcei(source, AL10.AL_SOURCE_RELATIVE, AL10.AL_TRUE);
        AL10.alSource3f(source, AL10.AL_POSITION, 0, 0, 0);
        AL10.alSourcef(source, AL10.AL_ROLLOFF_FACTOR, 0);
        volume();
        int err = AL10.alGetError();
        if (err != AL10.AL_NO_ERROR) throw new IllegalStateException("OpenAL error " + err);
    }

    void volume() {
        var o = Minecraft.getInstance().options;
        AL10.alSourcef(source, AL10.AL_GAIN, o.getSoundSourceVolume(SoundSource.MASTER) * o.getSoundSourceVolume(SoundSource.RECORDS));
    }

    void play() {
        if (started || source == 0) return;
        started = true;
        AL10.alSourcePlay(source);
    }

    boolean started() { return started; }

    boolean playing() {
        return source != 0 && AL10.alGetSourcei(source, AL10.AL_SOURCE_STATE) == AL10.AL_PLAYING;
    }

    /** Playback position in ms. */
    int positionMs() {
        return source == 0 ? 0 : Math.round(AL10.alGetSourcef(source, AL11.AL_SEC_OFFSET) * 1000f);
    }

    void close() {
        if (pcm != null) { LibCStdlib.free(pcm); pcm = null; }
        if (source != 0) { AL10.alSourceStop(source); AL10.alDeleteSources(source); source = 0; }
        if (buffer != 0) { AL10.alDeleteBuffers(buffer); buffer = 0; }
    }
}
