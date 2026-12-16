package dev.wifidiorama.ai

import dev.wifidiorama.FloorPlan
import dev.wifidiorama.Readings
import org.junit.Assert.*
import org.junit.Test

class PropagationModelTest {

    @Test
    fun wallMaterialAttenuationAndMeshGainBehavePhysically() {
        val planDrywall = FloorPlan.blank().apply {
            fillExample()
            setWallMaterial(0, 3, FloorPlan.WALL_DRYWALL)
            setWallMaterial(1, 2, FloorPlan.WALL_DRYWALL)
        }
        val planConcrete = FloorPlan.blank().apply {
            fillExample()
            setWallMaterial(0, 3, FloorPlan.WALL_CONCRETE)
            setWallMaterial(1, 2, FloorPlan.WALL_CONCRETE)
        }

        val params = PropagationModel.RfParams(
            routerX = 2.5f,
            routerZ = 5.5f,
            txPowerDbm = -34f,
            pathLossExponent = 2.6f
        )
        val gridDry = PropagationModel.computeGrid(planDrywall, params)
        val gridConcrete = PropagationModel.computeGrid(planConcrete, params)

        val avgDry = PropagationModel.roomAverages(gridDry, planDrywall)
        val avgConcrete = PropagationModel.roomAverages(gridConcrete, planConcrete)

        // Room 0 (router room) must be significantly stronger than far Room 2/3
        assertTrue(avgDry[0]!! > avgDry[3]!! + 8f)
        // Concrete wall between Room 0 and Room 3 must produce lower average RSSI in Room 3 than drywall
        assertTrue(
            "Concrete wall should attenuate Room 3 more than drywall",
            avgConcrete[3]!! < avgDry[3]!! - 3f
        )

        // Adding a Mesh node in Room 3 must improve Room 3 average signal substantially
        val withMesh = params.copy(extraNodeX = 8.5f, extraNodeZ = 5.8f)
        val gridMesh = PropagationModel.computeGrid(planConcrete, withMesh)
        val avgMesh = PropagationModel.roomAverages(gridMesh, planConcrete)
        assertTrue(
            "Mesh node in Room 3 should boost Room 3 signal",
            avgMesh[3]!! > avgConcrete[3]!! + 10f
        )
    }

    @Test
    fun unpaintedCellsRemainNaNAndMeasuredAnchoringShiftsTowardSample() {
        val plan = FloorPlan.blank()
        for (x in 0..4) for (z in 0..3) plan.paint(x + z * FloorPlan.W, 0)
        val params = PropagationModel.RfParams(routerX = 1.5f, routerZ = 1.5f)
        val raw = PropagationModel.computeGrid(plan, params)

        // Outside painted room (x=9.5, z=6.5) must be NaN
        val outsideIdx = 95 + 65 * PropagationModel.GRID_W
        assertTrue(raw[outsideIdx].isNaN())

        // Inside painted room (x=3.5, z=2.5) must be finite
        val insideIdx = 35 + 25 * PropagationModel.GRID_W
        assertTrue(raw[insideIdx].isFinite())

        val anchored = PropagationModel.computeGrid(
            plan,
            params,
            points = listOf(Readings.Point(3.5f, 2.5f, -75)),
            anchorMeasured = true
        )
        assertTrue(
            "Anchored heatmap should pull toward measured -75 dBm reading",
            anchored[insideIdx] < raw[insideIdx] - 5f
        )
    }
}
