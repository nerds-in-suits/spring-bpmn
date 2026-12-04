<?xml version="1.0" encoding="UTF-8"?>
<!--
  Converts a DMN 1.1 to 1.5 document to DMN 1.6, see DmnVersionPreProcessor.
  Whatever is not matched here is copied unchanged.
-->
<xsl:stylesheet version="1.0"
    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
    xmlns:dmn11="http://www.omg.org/spec/DMN/20151101/dmn.xsd"
    xmlns:dmn12="http://www.omg.org/spec/DMN/20180521/MODEL/"
    xmlns:dmn13="https://www.omg.org/spec/DMN/20191111/MODEL/"
    xmlns:dmn14="https://www.omg.org/spec/DMN/20211108/MODEL/"
    xmlns:dmn15="https://www.omg.org/spec/DMN/20230324/MODEL/"
    xmlns:dmndi12="http://www.omg.org/spec/DMN/20180521/DMNDI/"
    xmlns:dmndi13="https://www.omg.org/spec/DMN/20191111/DMNDI/">

  <xsl:template match="@*|node()">
    <xsl:copy>
      <xsl:apply-templates select="@*|node()"/>
    </xsl:copy>
  </xsl:template>

  <xsl:template match="dmn11:*|dmn12:*|dmn13:*|dmn14:*|dmn15:*">
    <xsl:element name="{name()}" namespace="https://www.omg.org/spec/DMN/20240513/MODEL/">
      <xsl:call-template name="attributes"/>
      <xsl:apply-templates select="node()"/>
    </xsl:element>
  </xsl:template>

  <!-- the variable of a business knowledge model comes before its logic since DMN 1.2 -->
  <xsl:template match="dmn11:businessKnowledgeModel" priority="1">
    <xsl:element name="{name()}" namespace="https://www.omg.org/spec/DMN/20240513/MODEL/">
      <xsl:call-template name="attributes"/>
      <xsl:apply-templates select="dmn11:description|dmn11:extensionElements"/>
      <xsl:apply-templates select="dmn11:variable"/>
      <xsl:apply-templates select="*[not(self::dmn11:description or self::dmn11:extensionElements
          or self::dmn11:variable)]"/>
    </xsl:element>
  </xsl:template>

  <xsl:template match="dmndi12:*|dmndi13:*">
    <xsl:element name="{name()}" namespace="https://www.omg.org/spec/DMN/20230324/DMNDI/">
      <xsl:call-template name="attributes"/>
      <xsl:apply-templates select="node()"/>
    </xsl:element>
  </xsl:template>

  <xsl:template name="attributes">
    <!-- keeps the other namespace declarations, which the QNames in attributes such as dmnElementRef need -->
    <xsl:variable name="prefix" select="substring-before(name(), ':')"/>
    <xsl:copy-of select="namespace::*[name() != $prefix and name() != '' and name() != 'xml']"/>
    <!-- the name is required since DMN 1.2 -->
    <xsl:if test="self::dmn11:import or self::dmn11:importedValues">
      <xsl:attribute name="name">
        <xsl:value-of select="@namespace"/>
      </xsl:attribute>
    </xsl:if>
    <xsl:apply-templates select="@*"/>
  </xsl:template>

  <!-- type references are no QNames since DMN 1.2 -->
  <xsl:template match="dmn11:*/@typeRef[contains(., ':')]">
    <xsl:attribute name="typeRef">
      <xsl:value-of select="substring-after(., ':')"/>
    </xsl:attribute>
  </xsl:template>

  <xsl:template match="dmn11:typeRef/text()[contains(., ':')]">
    <xsl:value-of select="substring-after(., ':')"/>
  </xsl:template>
</xsl:stylesheet>
