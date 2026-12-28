# Labelling guide

Guide version: `1`, approved by Roger on 27 December 2026

These rules say what to box in a photo or a video frame, and what to call it. The drawings here are generated.
For the commands and the file format, see [Labels](dataset.md#labels).

## Box the part you can see

![A sheep behind a hay bale. The right box stops at the bale. The wrong box includes a guess at the hidden part.](labelling/visible-part.svg)

- Draw the box tightly around the visible part of the animal, including its ears, horns, legs and tail.
- Do not guess at the part behind another sheep, a post or hay.
- Ignore thin things in front, such as wire and grass stems.
- Boxes of neighbouring sheep may overlap.

The visible part is something two people can agree on. Stock YOLO models are also trained on boxes of the visible part.

## Label a sheep if you can tell that it is one animal

![A sheep with its head and shoulder showing is labelled. A sheep with only its legs showing is unclear.](labelling/how-hidden.svg)

Label it `sheep` if you can see either of these:

- its head, or most of its head
- a part of its body with a clear outline, such as a rump or a back

If you can see only legs, an ear or a patch of wool, do not label it `sheep`. If no labelled sheep already covers that spot, box it as `unclear`.

An `unclear` area is not a sheep and not background. A detector is neither rewarded nor punished for what it finds there.

## Label a lamb as a sheep, and mark it

![A ewe labelled sheep, and a lamb labelled sheep with the lamb mark.](labelling/lambs.svg)

- A lamb gets the label `sheep`, so it counts as one.
- Add `"lamb": true`. The mark lets a later version count lambs separately without new labels.
- If you are not sure that it is a lamb, leave the mark out.

## Stop at the edge of the picture

![A sheep cut off by the left side of the picture. Its box stops at the edge.](labelling/cut-off.svg)

A sheep that the picture cuts off follows the same rules. Box the part inside the picture, as far as the edge.

## Box distant sheep one by one while you can tell them apart

![Five distant sheep, each with its own box. A denser group is one unclear area.](labelling/distant.svg)

- Look at the photo at full size.
- Give each sheep its own box, however many there are.
- Where you cannot tell one sheep from the next, or a sheep is less than 12 pixels tall, draw one `unclear` box around the group.
- Never draw one `sheep` box around several sheep.

## Label things that are not sheep

| Label | When to box it |
| --- | --- |
| `dog`, `person`, `vehicle` | Always |
| `hay`, `rock`, `stump` | When it is about the size of a sheep in that part of the picture, or a detector called it a sheep |
| `ground` | One large area of empty ground in each picture, if there is one |

These boxes record that somebody looked and found no sheep. Another animal, such as a cow or a goat, has no label yet. Tell Roger if one turns up.

## Say who made each box

Every box has `made_by`, which names the model or the person that drew it. If you change a box, put your own name on it.
Claude is a model, so its boxes say `"kind": "model"`.
