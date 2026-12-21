package copper.bridge.v1;

import com.badlogic.gdx.audio.*;
import com.badlogic.gdx.files.*;

import copper.bridge.annotation.*;
import copper.bridge.gen.*;

/**
 * One track in ART's MediaPlayer table. The loop flag and the volume are kept here because MediaPlayer has no getter
 * for either, and completion arrives as a bus event: the player answers on a thread of its own, the listener belongs
 * to the game's thread.
 */
public class BridgeMusic implements Music {
    private final int music;
    private boolean looping;
    private float volume = 1f;
    private OnCompletionListener listener;

    public BridgeMusic(FileHandle file) {
        this.music = JvmCall.newMusic(file.path(), file.readBytes());
        if (music > 0)
            MusicListeners.put(music, this::completed);
    }

    @Override
    @BridgeOverride
    public void play() {
        if (music > 0)
            JvmCall.playMusic(music);
    }

    @Override
    @BridgeOverride
    public void pause() {
        if (music > 0)
            JvmCall.pauseMusic(music);
    }

    @Override
    @BridgeOverride
    public void stop() {
        if (music > 0)
            JvmCall.stopMusic(music);
    }

    @Override
    @BridgeOverride
    public boolean isPlaying() {
        return music > 0 && JvmCall.isMusicPlaying(music);
    }

    @Override
    @BridgeOverride
    public void setLooping(boolean isLooping) {
        this.looping = isLooping;
        if (music > 0)
            JvmCall.setMusicLooping(music, isLooping);
    }

    @Override
    @BridgeOverride
    public boolean isLooping() {
        return looping;
    }

    @Override
    @BridgeOverride
    public void setVolume(float volume) {
        this.volume = volume;
        if (music > 0)
            JvmCall.setMusicVolume(music, volume);
    }

    @Override
    @BridgeOverride
    public float getVolume() {
        return volume;
    }

    @Override
    @BridgeOverride
    public void setPan(float pan, float volume) {
        this.volume = volume;
        if (music > 0)
            JvmCall.setMusicPan(music, pan, volume);
    }

    @Override
    @BridgeOverride
    public void setPosition(float position) {
        if (music > 0)
            JvmCall.setMusicPosition(music, position);
    }

    @Override
    @BridgeOverride
    public float getPosition() {
        return music <= 0 ? 0f : JvmCall.getMusicPosition(music);
    }

    @Override
    @BridgeOverride
    public void dispose() {
        if (music > 0) {
            MusicListeners.remove(music);
            JvmCall.disposeMusic(music);
        }
    }

    @Override
    @BridgeOverride
    public void setOnCompletionListener(OnCompletionListener listener) {
        this.listener = listener;
    }

    /** Runs on the game's thread, delivered by the branch's event. */
    private void completed() {
        OnCompletionListener current = listener;
        if (current != null)
            current.onCompletion(this);
    }
}
