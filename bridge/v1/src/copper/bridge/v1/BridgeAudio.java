package copper.bridge.v1;

import com.badlogic.gdx.*;
import com.badlogic.gdx.audio.*;
import com.badlogic.gdx.files.*;

import copper.bridge.annotation.*;
import copper.bridge.gen.*;

/**
 * libGDX audio for the bridge. Sound effects and music cross to ART, which owns the audio device; raw PCM devices
 * stay silent to keep the non-null contract.
 */
public class BridgeAudio implements Audio {

    @Override
    @BridgeOverride
    public AudioDevice newAudioDevice(int samplingRate, boolean isMono) {
        return new BridgeAudioDevice(isMono);
    }

    @Override
    @BridgeOverride
    public AudioRecorder newAudioRecorder(int samplingRate, boolean isMono) {
        return new BridgeAudioRecorder();
    }

    @Override
    @BridgeOverride
    public Sound newSound(FileHandle file) {
        return new BridgeSound(JvmCall.newSound(file.path(), file.readBytes()));
    }

    @Override
    @BridgeOverride
    public Music newMusic(FileHandle file) {
        return new BridgeMusic(file);
    }
}
