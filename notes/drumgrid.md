# Drum Machine Grids

Add drum grid modules, 4x8, 4x16, 4x32, 8x16, and 8x32.
These drum grid modules will be driven by an input index value just like the "table8" module.
A 4x8 grid would have 8 columns and 4 rows. Each row will have its own output jack.

And/or add a single row Rhythm/Grid track to the beatline module.
Draggable regions that snap to the beats.
Track settings editor allows one to see the grid division: beat, beat/2, beat/3
Can output MIDI NOTE or CONTROL_CHANGE messages or regular value messages.
Disconnect outputs if switched from MIDI to regular.

Allow value editing for the outgoing message.
For NOTE messages, we want to be able to edit the pitch or velocity.
For CONTROL_CHANGE messages, we want to be able to edit the controller number and value.
For regular value messages, we want to be able to edit the value.

When clicking on the grid in the beatline window, we should be able to edit one of the values:
pitch, controller value, or the regular value.
If the user simply clicks on a grid cell then it toggles on or off.
If they click then drag up or down by more than a threshold then they are editing the value.

The grid UI should show the on/off state and the current value.
It should also highlight the last triggered column.

We also want to be able to switch easily between grids in performance. 
