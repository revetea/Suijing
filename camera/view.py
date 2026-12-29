def suijing_view(self):
    """Whitelisted readiness data for the paired loopback client only."""
    st = self.fresh_status(max_age=0.7)
    pose = self._last_pose or {}
    output = {
        "fresh": st is not None,
        "mode": pose.get("mode"),
        "angle": pose.get("fov"),
        "offset": list(pose["xyz"]) if pose.get("mode") == 1 else None,
    }
    if st:
        for key in ("active_camera", "active_camera_kind", "active_camera_index",
                    "exterior_calibrated"):
            output[key] = st.get(key)
    return output
