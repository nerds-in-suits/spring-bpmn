<?xml version="1.0" encoding="UTF-8"?>
<!-- copies a BPMN document and names every process "Transformed" -->
<xsl:stylesheet version="1.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
    xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL">

  <xsl:template match="@*|node()">
    <xsl:copy>
      <xsl:apply-templates select="@*|node()"/>
    </xsl:copy>
  </xsl:template>

  <xsl:template match="bpmn:process">
    <xsl:copy>
      <xsl:apply-templates select="@*"/>
      <xsl:attribute name="name">Transformed</xsl:attribute>
      <xsl:apply-templates select="node()"/>
    </xsl:copy>
  </xsl:template>
</xsl:stylesheet>
