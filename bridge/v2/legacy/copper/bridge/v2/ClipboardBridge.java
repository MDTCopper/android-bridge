package copper.bridge.v2;

import io.anuke.arc.util.*;

import copper.bridge.annotation.*;
import copper.bridge.gen.*;

/** The floor's {@link Clipboard}: the text methods ART already exposes, behind the interface the game still asks for. */
@CompatRange(floor = "v65", ceiling = "v65")
final class ClipboardBridge implements Clipboard {

    @BridgeOverride
    public String getContents() {
        return JvmCall.getClipboardText();
    }

    @BridgeOverride
    public void setContents(String text) {
        JvmCall.setClipboardText(text);
    }
}
