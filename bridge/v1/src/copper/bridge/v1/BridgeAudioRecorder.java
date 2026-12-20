package copper.bridge.v1;

import com.badlogic.gdx.audio.*;

import copper.bridge.annotation.*;

/** A recorder that returns silence; the bridge has no microphone caller. */
public class BridgeAudioRecorder implements AudioRecorder {

    @Override
    @BridgeOverride
    public void read(short[] samples, int offset, int numSamples) {
    }

    @Override
    @BridgeOverride
    public void dispose() {
    }
}
