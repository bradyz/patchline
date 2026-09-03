# F-Droid packaging

This directory contains the draft metadata for `dev.patchline.recorder`. It is kept in the Patchline repository so the app’s F-Droid-facing description and build configuration evolve with the source.

## Before submitting

1. Publish the repository at `https://github.com/marcelrsoub/patchline`.
2. Create the signed source tag `v0.1.0` for the first public release.
3. Confirm the GitHub Actions build and the release APK on a physical Android device.
4. Update `dev.patchline.recorder.yml` if the repository URL or release commit changes.
5. Submit the metadata through the [F-Droid Quick Start Guide](https://f-droid.org/docs/Submitting_to_F-Droid_Quick_Start_Guide/) and follow the [fdroiddata contribution guide](https://gitlab.com/fdroid/fdroiddata/blob/master/CONTRIBUTING.md).

F-Droid review still needs to validate the dependency set, reproducibility, release process, and application behavior. The recipe is intentionally a draft until the upstream repository and first tag are public.
