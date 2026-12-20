package copper.bridge.v1;

import com.badlogic.gdx.utils.*;

import copper.bridge.annotation.*;
import copper.bridge.gen.*;

/** libGDX's clipboard, answered by the ART side, which owns the Android clipboard. */
public class BridgeClipboard implements Clipboard {

    @Override
    @BridgeOverride
    public String getContents() {
        return JvmCall.getClipboardText();
    }

    @Override
    @BridgeOverride
    public void setContents(String content) {
        JvmCall.setClipboardText(content);
    }
}
